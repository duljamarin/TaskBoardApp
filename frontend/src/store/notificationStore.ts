import { create } from 'zustand';
import { Notification } from '@/types';
import { notificationApi } from '@/api';

interface NotificationState {
  notifications: Notification[];
  unreadCount: number;
  loading: boolean;
  fetchUnreadCount: () => Promise<void>;
  fetchNotifications: () => Promise<void>;
  markAsRead: (id: number) => Promise<void>;
  markAllAsRead: () => Promise<void>;
  addNotification: (notification: Notification) => void;
}

export const useNotificationStore = create<NotificationState>()((set) => ({
  notifications: [],
  unreadCount: 0,
  loading: false,

  fetchUnreadCount: async () => {
    try {
      const count = await notificationApi.getUnreadCount();
      set({ unreadCount: count });
    } catch (error) {
      console.error('Failed to fetch unread count:', error);
    }
  },

  fetchNotifications: async () => {
    set({ loading: true });
    try {
      // The unread badge comes from the dedicated endpoint, not from counting this page. The feed
      // is capped at 100 per request server-side (@Max(100)) and defaults to 20, so counting the
      // page under-reports as soon as a user has more unread items than fit on it.
      const [{ notifications }, unreadCount] = await Promise.all([
        notificationApi.getNotifications(0, 20),
        notificationApi.getUnreadCount(),
      ]);
      set({ notifications, unreadCount, loading: false });
    } catch (error) {
      console.error('Failed to fetch notifications:', error);
      set({ loading: false });
    }
  },

  markAsRead: async (id: number) => {
    try {
      const updated = await notificationApi.markAsRead(id);
      set((state) => {
        // Decrement only if our copy still said unread. Clicking an item that a concurrent
        // read-all (or a second tab) already marked would otherwise drop the badge below the
        // real count.
        const wasUnread = state.notifications.some((n) => n.id === id && !n.read);
        return {
          notifications: state.notifications.map((n) => (n.id === id ? updated : n)),
          unreadCount: wasUnread ? Math.max(0, state.unreadCount - 1) : state.unreadCount,
        };
      });
    } catch (error) {
      console.error('Failed to mark notification as read:', error);
    }
  },

  markAllAsRead: async () => {
    try {
      await notificationApi.markAllAsRead();
      set((state) => ({
        notifications: state.notifications.map((n) => ({ ...n, read: true })),
        unreadCount: 0,
      }));
    } catch (error) {
      console.error('Failed to mark all as read:', error);
    }
  },

  addNotification: (notification: Notification) => {
    set((state) => {
      // Ignore a notification we already hold. A STOMP reconnect can redeliver, and the
      // at-least-once RabbitMQ path means the same event can arrive twice; without this the
      // badge drifts upward and the list shows duplicate rows.
      if (state.notifications.some((n) => n.id === notification.id)) return state;
      return {
        notifications: [notification, ...state.notifications],
        unreadCount: notification.read ? state.unreadCount : state.unreadCount + 1,
      };
    });
  },
}));
