import api from './axios';
import { Priority } from '../types';

export interface AnalyticsOverview {
  totalCardsCreated: number;
  totalCardsMoved: number;
  totalBoardsCreated: number;
  totalListsCreated: number;
  avgMovesPerCard: number;
  timestamp: number;
}

/**
 * Per-priority counts, keyed by the lowercased `Priority` enum name.
 *
 * The backend derives these keys from the enum itself (`AnalyticsService` iterates
 * `Priority.values()`), so every constant is always present and a newly added priority shows up
 * without a frontend change. Keying off `Priority` rather than hand-listing the buckets is what
 * matters here: the previous hand-written `{ low, medium, high }` silently dropped `critical`.
 */
export type PriorityDistribution = Record<Lowercase<Priority>, number>;

export interface CardMetrics {
  totalCreated: number;
  totalMoved: number;
  priorityDistribution: PriorityDistribution;
  timestamp: number;
}

export interface BoardMetrics {
  totalCreated: number;
  timestamp: number;
}

export interface AllMetrics {
  metrics: Record<string, number>;
  timestamp: number;
}

export const analyticsApi = {
  getOverview: async (): Promise<AnalyticsOverview> => {
    const response = await api.get<AnalyticsOverview>('/analytics/overview');
    return response.data;
  },

  getCardMetrics: async (): Promise<CardMetrics> => {
    const response = await api.get<CardMetrics>('/analytics/cards');
    return response.data;
  },

  getBoardMetrics: async (): Promise<BoardMetrics> => {
    const response = await api.get<BoardMetrics>('/analytics/boards');
    return response.data;
  },

  getAllMetrics: async (): Promise<AllMetrics> => {
    const response = await api.get<AllMetrics>('/analytics');
    return response.data;
  },

  // DELETE, not GET: resetting is destructive and admin-only on the server.
  resetMetrics: async (): Promise<void> => {
    await api.delete('/analytics/reset');
  },
};
