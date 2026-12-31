import { create } from 'zustand';
import { Board, List, Card, CreateBoardRequest, CreateListRequest, CreateCardRequest, UpdateCardRequest, CardMoveRequest } from '../types';
import { boardApi, listApi, cardApi } from '../api';
import { errorMessage, isConflict } from '../api/errors';

interface BoardState {
  boards: Board[];
  currentBoard: Board | null;
  loading: boolean;
  error: string | null;

  // Board actions
  fetchBoards: () => Promise<void>;
  fetchBoard: (id: number) => Promise<void>;
  createBoard: (data: CreateBoardRequest) => Promise<Board>;
  updateBoard: (id: number, data: CreateBoardRequest) => Promise<void>;
  deleteBoard: (id: number) => Promise<void>;

  // List actions
  createList: (data: CreateListRequest) => Promise<List>;
  updateList: (id: number, data: CreateListRequest) => Promise<void>;
  deleteList: (id: number) => Promise<void>;

  // Card actions
  createCard: (data: CreateCardRequest) => Promise<Card>;
  updateCard: (id: number, data: UpdateCardRequest) => Promise<void>;
  moveCard: (id: number, data: CardMoveRequest) => Promise<void>;
  deleteCard: (id: number) => Promise<void>;

  // Local state update
  moveCardLocally: (cardId: number, sourceListId: number, destListId: number, newPosition: number) => void;
  clearError: () => void;

  /** Re-reads the open board when a write fails with 409; a no-op for any other error. */
  resyncOnConflict: (error: unknown) => Promise<void>;
}

/**
 * Reindex `position` to match array order, keeping the identity of cards that already agree so
 * untouched cards do not re-render.
 */
const renumber = (cards: Card[]): Card[] =>
  cards.map((c, i) => (c.position === i ? c : { ...c, position: i }));

export const useBoardStore = create<BoardState>((set, get) => ({
  boards: [],
  currentBoard: null,
  loading: false,
  error: null,

  /**
   * Re-read the open board after a write lost a race.
   *
   * `Board`, `BoardList`, `Card` and `Comment` all carry a JPA `@Version`, so a write against a row
   * another user already changed comes back as 409. The local copy is stale at that point, and
   * reporting the error without re-reading leaves the user acting on data the server has moved on
   * from.
   */
  resyncOnConflict: async (error: unknown) => {
    if (!isConflict(error)) return;
    const { currentBoard } = get();
    if (!currentBoard) return;
    try {
      set({ currentBoard: await boardApi.getById(currentBoard.id) });
    } catch {
      // Best-effort: the original 409 is what the user is told about.
    }
  },

  fetchBoards: async () => {
    set({ loading: true, error: null });
    try {
      const boards = await boardApi.getAll();
      set({ boards, loading: false });
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to fetch boards'), loading: false });
    }
  },

  fetchBoard: async (id: number) => {
    set({ loading: true, error: null });
    try {
      const board = await boardApi.getById(id);
      set({ currentBoard: board, loading: false });
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to fetch board'), loading: false });
    }
  },

  createBoard: async (data: CreateBoardRequest) => {
    set({ loading: true, error: null });
    try {
      const board = await boardApi.create(data);
      set((state) => ({
        boards: [...state.boards, board],
        loading: false
      }));
      return board;
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to create board'), loading: false });
      throw error;
    }
  },

  updateBoard: async (id: number, data: CreateBoardRequest) => {
    set({ loading: true, error: null });
    try {
      const board = await boardApi.update(id, data);
      set((state) => ({
        boards: state.boards.map((b) => (b.id === id ? board : b)),
        currentBoard: state.currentBoard?.id === id ? board : state.currentBoard,
        loading: false,
      }));
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to update board'), loading: false });
      await get().resyncOnConflict(error);
      throw error;
    }
  },

  deleteBoard: async (id: number) => {
    set({ loading: true, error: null });
    try {
      await boardApi.delete(id);
      set((state) => ({
        boards: state.boards.filter((b) => b.id !== id),
        currentBoard: state.currentBoard?.id === id ? null : state.currentBoard,
        loading: false,
      }));
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to delete board'), loading: false });
      throw error;
    }
  },

  createList: async (data: CreateListRequest) => {
    set({ loading: true, error: null });
    try {
      const list = await listApi.create(data);
      set((state) => {
        if (state.currentBoard && state.currentBoard.id === data.boardId) {
          return {
            currentBoard: {
              ...state.currentBoard,
              lists: [...state.currentBoard.lists, { ...list, cards: [] }],
            },
            loading: false,
          };
        }
        return { loading: false };
      });
      return list;
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to create list'), loading: false });
      throw error;
    }
  },

  updateList: async (id: number, data: CreateListRequest) => {
    set({ loading: true, error: null });
    try {
      const list = await listApi.update(id, data);
      set((state) => {
        if (state.currentBoard) {
          return {
            currentBoard: {
              ...state.currentBoard,
              lists: state.currentBoard.lists.map((l) =>
                l.id === id ? { ...l, ...list } : l
              ),
            },
            loading: false,
          };
        }
        return { loading: false };
      });
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to update list'), loading: false });
      await get().resyncOnConflict(error);
      throw error;
    }
  },

  deleteList: async (id: number) => {
    set({ loading: true, error: null });
    try {
      await listApi.delete(id);
      set((state) => {
        if (state.currentBoard) {
          return {
            currentBoard: {
              ...state.currentBoard,
              lists: state.currentBoard.lists.filter((l) => l.id !== id),
            },
            loading: false,
          };
        }
        return { loading: false };
      });
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to delete list'), loading: false });
      await get().resyncOnConflict(error);
      throw error;
    }
  },

  createCard: async (data: CreateCardRequest) => {
    set({ loading: true, error: null });
    try {
      const card = await cardApi.create(data);
      set((state) => {
        if (state.currentBoard) {
          return {
            currentBoard: {
              ...state.currentBoard,
              lists: state.currentBoard.lists.map((l) =>
                l.id === data.listId
                  ? { ...l, cards: [...l.cards, card] }
                  : l
              ),
            },
            loading: false,
          };
        }
        return { loading: false };
      });
      return card;
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to create card'), loading: false });
      throw error;
    }
  },

  updateCard: async (id: number, data: UpdateCardRequest) => {
    set({ loading: true, error: null });
    try {
      const card = await cardApi.update(id, data);
      set((state) => {
        if (state.currentBoard) {
          return {
            currentBoard: {
              ...state.currentBoard,
              lists: state.currentBoard.lists.map((l) => ({
                ...l,
                cards: l.cards.map((c) => (c.id === id ? card : c)),
              })),
            },
            loading: false,
          };
        }
        return { loading: false };
      });
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to update card'), loading: false });
      await get().resyncOnConflict(error);
      throw error;
    }
  },

  moveCard: async (id: number, data: CardMoveRequest) => {
    try {
      await cardApi.move(id, data);
      // Refetch board to get updated state
      const { currentBoard } = get();
      if (currentBoard) {
        const board = await boardApi.getById(currentBoard.id);
        set({ currentBoard: board });
      }
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to move card') });
      throw error;
    }
  },

  deleteCard: async (id: number) => {
    set({ loading: true, error: null });
    try {
      await cardApi.delete(id);
      set((state) => {
        if (state.currentBoard) {
          return {
            currentBoard: {
              ...state.currentBoard,
              lists: state.currentBoard.lists.map((l) => ({
                ...l,
                cards: l.cards.filter((c) => c.id !== id),
              })),
            },
            loading: false,
          };
        }
        return { loading: false };
      });
    } catch (error: unknown) {
      set({ error: errorMessage(error, 'Failed to delete card'), loading: false });
      await get().resyncOnConflict(error);
      throw error;
    }
  },

  moveCardLocally: (cardId: number, sourceListId: number, destListId: number, newPosition: number) => {
    set((state) => {
      if (!state.currentBoard) return state;

      // Clone each list and its card array before touching them. `[...lists]` alone is a shallow
      // copy: the `cards` arrays are still the ones held in state, so splicing them mutated the
      // previous snapshot in place. With concurrent updates that let a WebSocket-driven re-render
      // read half-applied state, and left a rejected drag with nothing to roll back to.
      const lists = state.currentBoard.lists.map((l) => ({ ...l, cards: [...l.cards] }));
      const sourceList = lists.find((l) => l.id === sourceListId);
      const destList = lists.find((l) => l.id === destListId);

      if (!sourceList || !destList) return state;

      const cardIndex = sourceList.cards.findIndex((c) => c.id === cardId);
      if (cardIndex === -1) return state;

      const [card] = sourceList.cards.splice(cardIndex, 1);
      destList.cards.splice(newPosition, 0, { ...card, listId: destListId, position: newPosition });

      // Renumber both sides so positions stay contiguous after the splice. On a cross-list move the
      // source list is a different object and keeps a gap where the card was; every card after it
      // then holds a position one higher than its index, which the next drag reads back out of state
      // as its `targetPosition` and so lands one slot off. Within one list `sourceList === destList`,
      // so the single renumber already covers it.
      destList.cards = renumber(destList.cards);
      if (sourceList !== destList) {
        sourceList.cards = renumber(sourceList.cards);
      }

      return {
        currentBoard: {
          ...state.currentBoard,
          lists,
        },
      };
    });
  },

  clearError: () => set({ error: null }),
}));
