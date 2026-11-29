import { useCallback, useEffect, useRef } from 'react';
import { useChatStore } from '@/stores/chatStore';
import { randomId } from '@zerochat/shared';
import type { ServerMessage } from '@zerochat/shared';
import { useT } from '@/i18n/useT';

const WS_BASE = `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/ws`;

export function useWebSocket() {
  const { t } = useT();
  const typingTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const setWs = useChatStore((s) => s.setWs);
  const setConnected = useChatStore((s) => s.setConnected);
  const setRoomInfo = useChatStore((s) => s.setRoomInfo);
  const setPeerKey = useChatStore((s) => s.setPeerKey);
  const addEncryptedMessage = useChatStore((s) => s.addEncryptedMessage);
  const addDecryptedMessage = useChatStore((s) => s.addDecryptedMessage);
  const setPeerTyping = useChatStore((s) => s.setPeerTyping);
  const setPeerConnected = useChatStore((s) => s.setPeerConnected);
  const setError = useChatStore((s) => s.setError);
  const reset = useChatStore((s) => s.reset);
  const peerJoinedRef = useRef(false);

  const handleServerMessage = useCallback((msg: ServerMessage) => {
    switch (msg.type) {
      case 'room-created':
        setRoomInfo(msg.roomId, '');
        break;
      case 'room-joined':
        setRoomInfo(msg.roomId, msg.userId);
        break;
      case 'peer-joined':
        setPeerConnected(true);
        if (!peerJoinedRef.current) {
          peerJoinedRef.current = true;
          addDecryptedMessage({
            id: randomId(),
            content: t('chat.peerJoined'),
            isImage: false,
            fromMe: false,
            timestamp: Date.now(),
            isSystem: true,
          });
        }
        break;
      case 'peer-public-key':
        setPeerKey(msg.publicKey, msg.salt);
        setPeerConnected(true);
        break;
      case 'new-message':
        addEncryptedMessage({
          id: randomId(),
          encryptedData: msg.encryptedData,
          fromMe: false,
          timestamp: Date.now(),
        });
        break;
      case 'user-typing':
        setPeerTyping(true);
        if (typingTimerRef.current) clearTimeout(typingTimerRef.current);
        typingTimerRef.current = setTimeout(() => setPeerTyping(false), 2000);
        break;
      case 'peer-disconnected':
        setPeerConnected(false);
        setPeerTyping(false);
        break;
      case 'room-destroyed':
        reset();
        break;
      case 'error':
        setError(msg.message);
        break;
    }
  }, []);

  useEffect(() => {
    return () => {
      if (typingTimerRef.current) clearTimeout(typingTimerRef.current);
    };
  }, []);

  const connect = useCallback(() => {
    // Reuse existing connection if still open
    const existing = useChatStore.getState().ws;
    if (existing && (existing.readyState === WebSocket.OPEN || existing.readyState === WebSocket.CONNECTING)) {
      setConnected(true);
      setError(null);
      return;
    }

    const socket = new WebSocket(WS_BASE);
    setWs(socket); // Store immediately so Strict Mode remounts can find it
    socket.onopen = () => {
      setConnected(true);
      setError(null);
    };
    socket.onmessage = (event) => {
      try {
        const msg: ServerMessage = JSON.parse(event.data);
        handleServerMessage(msg);
      } catch {
        console.error('Failed to parse server message');
      }
    };
    socket.onclose = () => setConnected(false);
    socket.onerror = () => setError('连接失败');
  }, []);

  const send = useCallback((data: object) => {
    const ws = useChatStore.getState().ws;
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(data));
    }
  }, []);

  const disconnect = useCallback(() => {
    const ws = useChatStore.getState().ws;
    if (ws) {
      ws.close();
      setWs(null);
    }
  }, []);

  return { connect, send, disconnect };
}
