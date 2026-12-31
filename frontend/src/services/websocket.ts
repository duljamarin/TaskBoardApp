import { Client, IMessage, StompSubscription } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { Card, Notification } from '../types';

/**
 * The payload the backend attaches to a board broadcast.
 *
 * `WebSocketController` sends a different shape per event type, so only the fields consumers
 * actually read are named; the index signature keeps the rest reachable without re-widening the
 * whole payload to `any`. Every named field is optional because no single event carries all of
 * them — callers must narrow before use.
 */
export interface WebSocketPayload {
  card?: Card;
  fromListId?: number;
  toListId?: number;
  [key: string]: unknown;
}

export interface WebSocketMessage {
  type: string;
  data?: WebSocketPayload;
  timestamp?: string;
  userId?: number;
  username?: string;
  boardId?: number;
}

type MessageCallback = (message: WebSocketMessage) => void;

class WebSocketService {
  private client: Client | null = null;
  private connected: boolean = false;
  private subscriptions: Map<string, StompSubscription> = new Map();
  private messageCallbacks: Map<number, MessageCallback[]> = new Map();
  private cardCallbacks: Map<number, MessageCallback[]> = new Map();

  /**
   * Connect to WebSocket server with JWT authentication
   */
  connect(token: string): Promise<void> {
    return new Promise((resolve, reject) => {
      if (this.connected) {
        resolve();
        return;
      }

      try {
        this.client = new Client({
          webSocketFactory: () => new SockJS('http://localhost:8080/ws'),
          connectHeaders: {
            Authorization: `Bearer ${token}`,
          },
          debug: (str) => {
            console.log('[WebSocket Debug]', str);
          },
          reconnectDelay: 5000,
          heartbeatIncoming: 4000,
          heartbeatOutgoing: 4000,
          onConnect: () => {
            console.log('✅ WebSocket connected successfully');
            this.connected = true;
            resolve();
          },
          onStompError: (frame) => {
            console.error('❌ WebSocket STOMP error:', frame.headers['message']);
            console.error('Details:', frame.body);
            this.connected = false;
            reject(new Error(frame.headers['message']));
          },
          onWebSocketError: (error) => {
            console.error('❌ WebSocket connection error:', error);
            this.connected = false;
            reject(error);
          },
          onDisconnect: () => {
            console.log('🔌 WebSocket disconnected');
            this.connected = false;
          },
        });

        this.client.activate();
      } catch (error) {
        console.error('❌ Failed to create WebSocket client:', error);
        reject(error);
      }
    });
  }

  /**
   * Subscribe to board updates
   */
  subscribeToBoard(boardId: number, callback: MessageCallback): void {
    if (!this.client || !this.connected) {
      console.warn('⚠️ WebSocket not connected. Cannot subscribe to board:', boardId);
      return;
    }

    const destination = `/topic/board/${boardId}`;
    const subscriptionKey = `board-${boardId}`;

    // Store callback
    if (!this.messageCallbacks.has(boardId)) {
      this.messageCallbacks.set(boardId, []);
    }
    this.messageCallbacks.get(boardId)?.push(callback);

    // Only subscribe once per board
    if (this.subscriptions.has(subscriptionKey)) {
      console.log('📡 Already subscribed to board:', boardId);
      return;
    }

    const subscription = this.client.subscribe(destination, (message: IMessage) => {
      try {
        const data: WebSocketMessage = JSON.parse(message.body);
        console.log('📨 Received WebSocket message:', data);

        // Call all callbacks for this board
        const callbacks = this.messageCallbacks.get(boardId) || [];
        callbacks.forEach((cb) => cb(data));
      } catch (error) {
        console.error('❌ Failed to parse WebSocket message:', error);
      }
    });

    this.subscriptions.set(subscriptionKey, subscription);
    console.log('✅ Subscribed to board updates:', boardId);

    // Send subscription acknowledgment
    this.sendMessage(`/app/board/${boardId}/subscribe`, {});
  }

  /**
   * Unsubscribe from board updates
   */
  unsubscribeFromBoard(boardId: number): void {
    const subscriptionKey = `board-${boardId}`;
    const subscription = this.subscriptions.get(subscriptionKey);

    if (subscription) {
      subscription.unsubscribe();
      this.subscriptions.delete(subscriptionKey);
      this.messageCallbacks.delete(boardId);
      console.log('🔕 Unsubscribed from board:', boardId);
    }
  }

  /**
   * Subscribe to card-level events (e.g. comments added/updated/deleted)
   */
  subscribeToCard(cardId: number, callback: MessageCallback): void {
    if (!this.client || !this.connected) {
      console.warn('⚠️ WebSocket not connected. Cannot subscribe to card:', cardId);
      return;
    }

    const destination = `/topic/card/${cardId}`;
    const subscriptionKey = `card-${cardId}`;

    if (!this.cardCallbacks.has(cardId)) {
      this.cardCallbacks.set(cardId, []);
    }
    this.cardCallbacks.get(cardId)?.push(callback);

    if (this.subscriptions.has(subscriptionKey)) {
      console.log('📡 Already subscribed to card:', cardId);
      return;
    }

    const subscription = this.client.subscribe(destination, (message: IMessage) => {
      try {
        const data: WebSocketMessage = JSON.parse(message.body);
        console.log('📨 Received card WebSocket message:', data);
        const callbacks = this.cardCallbacks.get(cardId) || [];
        callbacks.forEach((cb) => cb(data));
      } catch (error) {
        console.error('❌ Failed to parse card WebSocket message:', error);
      }
    });

    this.subscriptions.set(subscriptionKey, subscription);
    console.log('✅ Subscribed to card updates:', cardId);
  }

  /**
   * Unsubscribe from card updates
   */
  unsubscribeFromCard(cardId: number): void {
    const subscriptionKey = `card-${cardId}`;
    const subscription = this.subscriptions.get(subscriptionKey);

    if (subscription) {
      subscription.unsubscribe();
      this.subscriptions.delete(subscriptionKey);
      this.cardCallbacks.delete(cardId);
      console.log('🔕 Unsubscribed from card:', cardId);
    }
  }

  /**
   * Send a message to the server
   */
  sendMessage(destination: string, body: unknown): void {
    if (!this.client || !this.connected) {
      console.warn('⚠️ WebSocket not connected. Cannot send message.');
      return;
    }

    this.client.publish({
      destination,
      body: JSON.stringify(body),
    });
  }

  /**
   * Send card move event
   */
  sendCardMove(boardId: number, cardId: number, newListId: number, newPosition: number): void {
    this.sendMessage(`/app/board/${boardId}/card-move`, {
      cardId,
      newListId,
      newPosition,
    });
  }

  /**
   * Subscribe to user-specific notifications
   */

  subscribeToNotifications(userId: number, callback: (notification: Notification) => void): void {
    if (!this.client || !this.connected) {
      console.warn('WebSocket not connected. Cannot subscribe to notifications.');
      return;
    }

    const destination = `/topic/notifications/${userId}`;
    const subscriptionKey = 'user-notifications';

    if (this.subscriptions.has(subscriptionKey)) return;

    const subscription = this.client.subscribe(destination, (message: IMessage) => {
      try {
        const data = JSON.parse(message.body) as Notification;
        callback(data);
      } catch (error) {
        console.error('Failed to parse notification message:', error);
      }
    });

    this.subscriptions.set(subscriptionKey, subscription);
  }

  /**
   * Unsubscribe from notifications
   */
  unsubscribeFromNotifications(): void {
    const subscriptionKey = 'user-notifications';
    const subscription = this.subscriptions.get(subscriptionKey);
    if (subscription) {
      subscription.unsubscribe();
      this.subscriptions.delete(subscriptionKey);
    }
  }

  /**
   * Disconnect from WebSocket
   */
  disconnect(): void {
    if (this.client) {
      // Unsubscribe from all topics
      this.subscriptions.forEach((subscription) => subscription.unsubscribe());
      this.subscriptions.clear();
      this.messageCallbacks.clear();

      // Deactivate client
      this.client.deactivate();
      this.client = null;
      this.connected = false;
      this.cardCallbacks.clear();
      console.log('👋 WebSocket disconnected');
    }
  }

  /**
   * Check if WebSocket is connected
   */
  isConnected(): boolean {
    return this.connected;
  }
}

// Export singleton instance
export const websocketService = new WebSocketService();

