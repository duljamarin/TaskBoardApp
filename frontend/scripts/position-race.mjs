/**
 * Focused reproduction of the card-position corruption found by concurrent-sim.mjs.
 *
 * Hypothesis: CardMovementService.moveCard reads the card (and therefore its oldListId/oldPosition)
 * BEFORE taking the pessimistic list locks. Concurrent moves serialize on the locks, but each
 * transaction then runs its shift arithmetic against the position the card had before it waited —
 * a stale value — so the increment/decrement ranges are wrong and positions collide.
 *
 * Usage: node scripts/position-race.mjs [concurrency]
 */
const API = 'http://localhost:8080/api/v1';
const N = Number(process.argv[2] || 4);
const RUN = Date.now().toString(36);

async function http(method, path, options) {
  const { token, body } = options || {};
  const res = await fetch(API + path, {
    method,
    headers: Object.assign({ 'Content-Type': 'application/json' }, token ? { Authorization: 'Bearer ' + token } : {}),
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  return { status: res.status, data };
}

async function auth(i) {
  const username = 'race' + RUN + i;
  const password = 'Password123!';
  let r = await http('POST', '/auth/register', {
    body: { username, email: username + '@example.com', password, fullName: 'Race ' + i },
  });
  if (r.status >= 400) r = await http('POST', '/auth/login', { body: { username, password } });
  return { username, token: r.data.accessToken, userId: r.data.userId };
}

const snapshot = async (token, boardId) => {
  const b = await http('GET', '/boards/' + boardId, { token });
  return (b.data.lists || []).map((l) => ({
    name: l.name,
    cards: (l.cards || []).map((c) => ({ id: c.id, position: c.position })).sort((x, y) => x.position - y.position),
  }));
};

function report(label, lists) {
  console.log('\n' + label);
  let broken = false;
  for (const l of lists) {
    const pos = l.cards.map((c) => c.position);
    const dupes = pos.length !== new Set(pos).size;
    const contiguous = pos.every((p, i) => p === i);
    if (dupes || !contiguous) broken = true;
    console.log(
      '  ' + l.name.padEnd(8) + ' positions=[' + pos.join(',') + ']' +
      (dupes ? '  <-- DUPLICATE POSITIONS' : '') +
      (!contiguous && !dupes ? '  <-- NOT CONTIGUOUS' : '')
    );
  }
  return broken;
}

async function main() {
  const users = [];
  for (let i = 0; i < N; i++) users.push(await auth(i));
  const owner = users[0];

  const board = (await http('POST', '/boards', { token: owner.token, body: { name: 'Race ' + RUN } })).data;
  for (const u of users.slice(1)) {
    await http('POST', '/boards/' + board.id + '/members/' + u.userId + '?role=EDITOR', { token: owner.token });
  }
  const todo = (await http('POST', '/lists', { token: owner.token, body: { boardId: board.id, name: 'To Do', position: 0 } })).data;
  const doing = (await http('POST', '/lists', { token: owner.token, body: { boardId: board.id, name: 'Doing', position: 1 } })).data;

  // Seed sequentially so the starting state is provably clean.
  const cards = [];
  for (let i = 0; i < N; i++) {
    const c = await http('POST', '/cards', {
      token: owner.token, body: { listId: todo.id, title: 'Card ' + i, priority: 'LOW' },
    });
    cards.push(c.data);
  }
  console.log('Seeded ' + cards.length + ' cards sequentially.');
  report('BEFORE (sequential writes):', await snapshot(owner.token, board.id));

  // Every user moves THE SAME card at the same instant, alternating target list.
  const res = await Promise.all(
    users.map((u, i) =>
      http('POST', '/cards/' + cards[0].id + '/move', {
        token: u.token,
        body: { newListId: i % 2 === 0 ? doing.id : todo.id, newPosition: 0 },
      })
    )
  );
  console.log('\nConcurrent move statuses: ' + res.map((r) => r.status).join(','));

  await new Promise((r) => setTimeout(r, 1500));
  const after = await snapshot(owner.token, board.id);
  const broken = report('AFTER (' + N + ' concurrent moves of ONE card):', after);

  const total = after.reduce((n, l) => n + l.cards.length, 0);
  console.log('\nCards still present: ' + total + '/' + cards.length);
  console.log(broken ? '\nRESULT: position invariant VIOLATED' : '\nRESULT: positions intact');
  process.exit(broken ? 1 : 0);
}

main().catch((e) => { console.error('ERROR: ' + e.message); process.exit(2); });
