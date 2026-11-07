// Auth types
export interface LoginRequest {
  username: string;
  password: string;
}

export interface RegisterRequest {
  username: string;
  email: string;
  password: string;
  fullName?: string;
}

export interface AuthResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  userId: number;
  username: string;
  email: string;
  roles: string[];
}

// Admin types
export interface UserDTO {
  id: number;
  username: string;
  email: string;
  fullName?: string;
  active: boolean;
  roles: string[];
  createdAt: string;
  updatedAt: string;
}

export interface RoleAssignmentRequest {
  roleName: string;
}

// Board types
/** Mirrors the backend `BoardMemberRole` enum. */
export type BoardMemberRole = 'OWNER' | 'EDITOR' | 'MEMBER';

export interface BoardMember {
  id: number;
  userId: number;
  username: string;
  fullName?: string;
  role: BoardMemberRole;
  createdAt: string;
}

export interface Board {
  id: number;
  name: string;
  description?: string;
  color: string;
  ownerId: number;
  ownerUsername: string;
  archived: boolean;
  /** Empty unless the board was loaded through an endpoint that fetches its lists. */
  lists: List[];
  /** Owner first, then alphabetically by username within a role. */
  members: BoardMember[];
  createdAt: string;
  updatedAt: string;
}

export interface CreateBoardRequest {
  name: string;
  description?: string;
  color?: string;
  /** Admin-only override; the backend defaults to the authenticated user. */
  ownerId?: number;
}

// List types
export interface List {
  id: number;
  name: string;
  boardId: number;
  position: number;
  cards: Card[];
  createdAt: string;
  updatedAt: string;
}

export interface CreateListRequest {
  name: string;
  boardId: number;
  position?: number;
}

// Card types
export type Priority = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';

// Label types
export interface Label {
  id: number;
  name: string;
  color: string;
  boardId: number;
  createdAt: string;
  updatedAt: string;
}

export interface CreateLabelRequest {
  name: string;
  color?: string;
}

export interface Card {
  id: number;
  title: string;
  description?: string;
  boardId: number;
  listId: number;
  listName: string;
  position: number;
  assignedToId?: number;
  assignedToUsername?: string;
  assignedToFullName?: string;
  priority: Priority;
  dueDate?: string;
  labels: Label[];
  createdAt: string;
  updatedAt: string;
}

export interface CreateCardRequest {
  title: string;
  description?: string;
  listId: number;
  position?: number;
  priority?: Priority;
  dueDate?: string;
  assignedToId?: number;
}

/**
 * Payload for `PUT /cards/{id}` (backend `UpdateCardRequest`). The card keeps its current list
 * and position, so neither is sent — use `cardApi.move` to relocate a card.
 */
export interface UpdateCardRequest {
  title: string;
  description?: string;
  priority?: Priority;
  dueDate?: string;
  assignedToId?: number;
}

export interface CardMoveRequest {
  newListId: number;
  newPosition: number;
}

// User types
export interface User {
  id: number;
  username: string;
  email: string;
  fullName?: string;
}

// Comment types
export interface Comment {
  id: number;
  cardId: number;
  authorId: number | null;
  authorUsername: string | null;
  authorFullName: string | null;
  content: string;
  edited: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateCommentRequest {
  content: string;
}

// User summary for assignment dropdowns
export interface UserSummary {
  id: number;
  username: string;
  fullName: string | null;
}

// Activity log types
/** Mirrors the backend `ActivityType` enum. */
export type ActivityType =
  | 'BOARD_CREATED'
  | 'BOARD_UPDATED'
  | 'BOARD_ARCHIVED'
  | 'LIST_CREATED'
  | 'LIST_UPDATED'
  | 'LIST_DELETED'
  | 'CARD_CREATED'
  | 'CARD_UPDATED'
  | 'CARD_MOVED'
  | 'CARD_DELETED'
  | 'COMMENT_ADDED';

export interface ActivityLog {
  id: number;
  boardId: number;
  boardName: string;
  /** Null for system-initiated activity. */
  userId: number | null;
  username: string | null;
  activityType: ActivityType;
  description: string;
  /** Free-form JSON recorded with the activity; `{}` when nothing was captured. */
  metadata: Record<string, unknown>;
  createdAt: string;
}

// Notification types
export interface Notification {
  id: number;
  type: string;
  title: string;
  message: string;
  referenceId: number | null;
  referenceType: string | null;
  read: boolean;
  createdAt: string;
}

