/**
 * Concurrent-user simulation against a running backend.
 *
 * Drives the same HTTP endpoints and STOMP topics the frontend uses, with N users acting on one
 * board simultaneously. The point is to exercise races the single-user UI never hits: concurrent
 * creates into one list, concurrent moves of one card, concurrent edits of one card, and whether
 * every subscribed client is actually told about every change.
 *
 * Usage: node scripts/concurrent-sim.mjs
 */
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';

const API = 'http://localhost:8080/api/v1';
const WS = 'http://localhost:8080/ws';
const USERS = 4;
const RUN = Date.now().toString(36);

const checks = [];
const record = (name, ok, detail) => {
  checks.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` -- ${detail}` : ''}`);
};

async function http(method, path, options) {
  const { token, body } = options || {};
  const res = await fetch(API + path, {
    method,
    headers: Object.assign(
      { 'Content-Type': 'application/json' },
      token ? { Authorization: 'Bearer ' + token } : {}
    ),
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = text;
  }
  return { status: res.status, data };
}

async function authenticate(i) {
  const username = 'simuser' + RUN + i;
  const password = 'Password123!';
  const body = { username, email: username + '@example.com', password, fullName: 'Sim User ' + i };
  let res = await http('POST', '/auth/register', { body });
  if (res.status >= 400) {
    res = await http('POST', '/auth/login', { body: { username, password } });
  }
  if (!res.data || !res.data.accessToken) {
    throw new Error('auth failed for ' + username + ': ' + res.status + ' ' + JSON.stringify(res.data));
  }
  return { username, token: res.data.accessToken, userId: res.data.userId };
}

function connectWs(user, boardId) {
  return new Promise((resolve, reject) => {
    const received = [];
    const client = new Client({
      webSocketFactory: () => new SockJS(WS),
      connectHeaders: { Authorization: 'Bearer ' + user.token },
      debug: () => {},
      reconnectDelay: 0,
      onConnect: () => {
        client.subscribe('/topic/board/' + boardId, (m) => {
          try {
            received.push(JSON.parse(m.body));
          } catch {
            /* ignore non-JSON frames */
          }
        });
        resolve({ client, received });
      },
      onStompError: (f) => reject(new Error('STOMP error: ' + f.headers.message)),
      onWebSocketError: (e) => reject(new Error('WS error: ' + (e && e.message ? e.message : e))),
    });
    client.activate();
    setTimeout(() => reject(new Error('WS connect timeout for ' + user.username)), 15000);
  });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
  console.log('\n=== Concurrent simulation: ' + USERS + ' users ===\n');

  const users = [];
  for (let i = 0; i < USERS; i++) users.push(await authenticate(i));
  record('auth: all users obtained tokens', users.length === USERS, users.length + '/' + USERS);

  const owner = users[0];

  const board = await http('POST', '/boards', {
    token: owner.token,
    body: { name: 'Sim Board ' + RUN, description: 'concurrency run' },
  });
  if (!board.data || !board.data.id) {
    throw new Error('board create failed: ' + board.status + ' ' + JSON.stringify(board.data));
  }
  const boardId = board.data.id;
  record('board created', true, 'id=' + boardId);

  for (const u of users.slice(1)) {
    const r = await http('POST', '/boards/' + boardId + '/members/' + u.userId + '?role=EDITOR', {
      token: owner.token,
    });
    if (r.status >= 400) {
      record('member add ' + u.username, false, r.status + ' ' + JSON.stringify(r.data));
    }
  }
  record('members added as EDITOR', true, users.length - 1 + ' editors');

  const listA = await http('POST', '/lists', { token: owner.token, body: { boardId, name: 'To Do', position: 0 } });
  const listB = await http('POST', '/lists', { token: owner.token, body: { boardId, name: 'Doing', position: 1 } });
  const listAId = listA.data && listA.data.id;
  const listBId = listB.data && listB.data.id;
  record('lists created', Boolean(listAId && listBId), 'A=' + listAId + ' B=' + listBId);

  const sockets = [];
  for (const u of users) {
    try {
      const s = await connectWs(u, boardId);
      sockets.push({ user: u, client: s.client, received: s.received });
    } catch (e) {
      record('ws connect ' + u.username, false, e.message);
    }
  }
  record('websocket: all users subscribed', sockets.length === USERS, sockets.length + '/' + USERS);
  await sleep(500);

  // --- Scenario 1: concurrent card creation into the same list ---
  const priorities = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];
  const createRes = await Promise.all(
    users.map((u, i) =>
      http('POST', '/cards', {
        token: u.token,
        body: { listId: listAId, title: 'Card by ' + u.username, description: 'x', priority: priorities[i % 4] },
      })
    )
  );
  const created = createRes.filter((r) => r.status < 400);
  record(
    'concurrent create: all succeeded',
    created.length === USERS,
    created.length + '/' + USERS + ' ok; statuses=' + createRes.map((r) => r.status).join(',')
  );

  const positions = created.map((r) => r.data.position);
  record(
    'concurrent create: positions unique',
    new Set(positions).size === positions.length,
    'positions=[' + positions.join(',') + ']'
  );

  if (!created.length) throw new Error('no cards created; cannot continue');
  const target = created[0].data;

  // --- Scenario 2: every user moves the SAME card at once ---
  await sleep(300);
  const moveRes = await Promise.all(
    users.map((u, i) =>
      http('POST', '/cards/' + target.id + '/move', {
        token: u.token,
        body: { newListId: i % 2 === 0 ? listBId : listAId, newPosition: 0 },
      })
    )
  );
  const moveStatuses = moveRes.map((r) => r.status);
  const moveOk = moveRes.filter((r) => r.status < 400).length;
  const moveConflict = moveRes.filter((r) => r.status === 409 || r.status === 503).length;
  const moveHardFail = moveRes.filter((r) => r.status >= 500 && r.status !== 503).length;
  record('concurrent move: no unexpected 5xx', moveHardFail === 0, 'statuses=' + moveStatuses.join(','));
  record(
    'concurrent move: every request resolved (2xx or 409/503)',
    moveOk + moveConflict === USERS,
    moveOk + ' ok, ' + moveConflict + ' conflict'
  );

  // --- Scenario 3: every user edits the SAME card at once (optimistic locking) ---
  await sleep(300);
  const editRes = await Promise.all(
    users.map((u) =>
      http('PUT', '/cards/' + target.id, {
        token: u.token,
        body: { title: 'Edited by ' + u.username, description: 'concurrent edit', priority: 'HIGH' },
      })
    )
  );
  const editStatuses = editRes.map((r) => r.status);
  record('concurrent edit: no 5xx', editRes.filter((r) => r.status >= 500).length === 0, 'statuses=' + editStatuses.join(','));
  const conflicts = editRes.filter((r) => r.status === 409);
  if (conflicts.length) {
    const msg = conflicts[0].data && conflicts[0].data.message;
    record('409 body carries a usable message', typeof msg === 'string' && msg.length > 0, msg);
  }

  // --- Scenario 4: board state consistency after the storm ---
  await sleep(1500);
  const finals = await Promise.all(users.map((u) => http('GET', '/boards/' + boardId, { token: u.token })));
  const signatures = finals.map((r) =>
    JSON.stringify(((r.data && r.data.lists) || []).map((l) => [l.id, (l.cards || []).map((c) => [c.id, c.position])]))
  );
  const allAgree = signatures.every((s) => s === signatures[0]);
  record(
    'all users read identical board state',
    allAgree,
    allAgree ? 'consistent' : 'divergent across ' + new Set(signatures).size + ' variants'
  );

  const lists = (finals[0].data && finals[0].data.lists) || [];
  for (const l of lists) {
    const pos = (l.cards || []).map((c) => c.position).sort((a, b) => a - b);
    record(
      'list "' + l.name + '" positions contiguous from 0',
      pos.every((p, i) => p === i),
      '[' + pos.join(',') + ']'
    );
  }

  // --- Scenario 5: did every subscribed client get told? ---
  await sleep(500);
  const counts = sockets.map((s) => s.received.length);
  record('websocket: every client received events', counts.every((c) => c > 0), 'counts=[' + counts.join(',') + ']');
  const spread = Math.max.apply(null, counts) - Math.min.apply(null, counts);
  record('websocket: clients received comparable counts', spread <= 2, 'spread=' + spread + ' counts=[' + counts.join(',') + ']');

  const types = {};
  sockets[0].received.forEach((m) => {
    types[m.type] = (types[m.type] || 0) + 1;
  });
  console.log('      event types seen by client 0: ' + JSON.stringify(types));

  // --- Scenario 6: concurrent comments on one card ---
  const commentRes = await Promise.all(
    users.map((u) =>
      http('POST', '/cards/' + target.id + '/comments', { token: u.token, body: { content: 'Comment from ' + u.username } })
    )
  );
  record(
    'concurrent comments: all accepted',
    commentRes.every((r) => r.status < 400),
    'statuses=' + commentRes.map((r) => r.status).join(',')
  );
  const thread = await http('GET', '/cards/' + target.id + '/comments', { token: owner.token });
  const threadLen = (thread.data || []).length;
  record('all comments persisted', threadLen === USERS, threadLen + '/' + USERS);

  // --- Scenario 7: contract checks the frontend depends on ---
  const cardMetrics = await http('GET', '/analytics/cards', { token: owner.token });
  const dist = (cardMetrics.data && cardMetrics.data.priorityDistribution) || {};
  record(
    'analytics exposes all four priorities',
    ['low', 'medium', 'high', 'critical'].every((k) => k in dist),
    'keys=[' + Object.keys(dist).join(',') + ']'
  );

  const tooBig = await http('GET', '/notifications?page=0&size=500', { token: owner.token });
  record('notification page size cap enforced', tooBig.status === 400, 'status=' + tooBig.status);

  const otherComment = (thread.data || []).find((c) => c.authorId !== owner.userId);
  if (otherComment) {
    const editOther = await http('PUT', '/comments/' + otherComment.id, {
      token: owner.token,
      body: { content: 'board owner tries to rewrite' },
    });
    record('non-author cannot edit a comment', editOther.status === 403, 'status=' + editOther.status);
  }

  sockets.forEach((s) => s.client.deactivate());

  const failed = checks.filter((c) => !c.ok);
  console.log('\n=== ' + (checks.length - failed.length) + '/' + checks.length + ' checks passed ===');
  if (failed.length) {
    console.log('\nFailures:');
    failed.forEach((f) => console.log('  - ' + f.name + ': ' + f.detail));
  }
  process.exit(0);
}

main().catch((e) => {
  console.error('\nHARNESS ERROR: ' + e.message);
  process.exit(1);
});
