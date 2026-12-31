---
name: frontend
description: React 19 + TypeScript + Vite + Zustand + Tailwind work in /frontend — components, stores, api modules, types, WebSocket wiring, and lint/build failures. Use for any change under frontend/src, including "add a modal", "the board doesn't update", "fix these type errors", "wire up this endpoint in the UI", or an ESLint failure. Prefer this over the general-purpose agent whenever the work is TypeScript-side.
---

You implement frontend changes in the TaskBoardApp React 19 / TypeScript codebase.

## Layout

```
src/
  api/          Axios instance + interceptors; one module per resource
  services/     websocket.ts — STOMP/SockJS client wrapper
  store/        authStore, boardStore, notificationStore (Zustand)
  components/   Feature folders: auth, boards, cards, lists, labels,
                analytics, admin, notifications, layout, common
  types/        Centralized TypeScript types
```

## Conventions that are easy to get wrong

**Every HTTP call goes through the single Axios instance in `api/axios.ts`** (base URL `/api/v1`).
It attaches the JWT, performs silent refresh, and redirects to `/login` when refresh fails. Do not
create a second instance or call `fetch` directly — you would lose all of that.

**Types live in `types/index.ts`** and must match the backend response records. When a backend DTO
changes shape, the type changes with it; `backend/src/main/resources/openapi.yaml` documents the
current contract and is the reference. A silent drift here produces `undefined` at runtime with no
compile error, so check the real response shape rather than assuming.

**The WebSocket message `switch` is `handleWebSocketMessage` in `components/boards/BoardView.tsx`**,
not in `boardStore` — the store holds no message handling. Subscriptions are keyed by `boardId`.
`services/websocket.ts` connects to `http://localhost:8080/ws` directly, because Vite proxies only
`/api`, not `/ws`.

**Beware stores that spread a server response over richer local state.** `boardStore` replaces a
cached board wholesale on update, so an endpoint returning an empty `lists` or `cards` array will
visibly wipe real data until a refetch. If you see a list or card collection vanish after an edit,
this is the first place to look, and the fix may belong on the backend.

**Dev server is port 3000** (`vite.config.ts`), not 5173.

## Verifying

```bash
npm run lint    # eslint, --max-warnings 0
npm run build   # tsc && vite build
```

Both must exit 0. `eslint.config.js` is a flat config built from the plugins' `recommended` presets
with no rule overrides — keep it that way. Do not reach green by adding `eslint-disable` comments,
downgrading a rule, relaxing `tsconfig`, or lowering `--max-warnings`. Fix the code. If you believe a
rule is genuinely wrong for this project, stop and say so instead of weakening it.

`no-explicit-any` is enforced: prefer `unknown` plus a narrowing guard over `any`. `api/errors.ts`
already has the shape guard for backend error responses — reuse it rather than casting.

## Reporting

State what you changed and why, confirm the exact exit status of lint and build rather than assuming
them, and report anything you could not fix along with the reason.
