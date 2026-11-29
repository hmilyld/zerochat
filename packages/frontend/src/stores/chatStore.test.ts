import { beforeEach, describe, expect, it } from 'vitest';
import { useChatStore } from './chatStore.ts';

beforeEach(() => {
  useChatStore.getState().reset();
});

describe('chatStore', () => {
  it('starts from a clean state', () => {
    const state = useChatStore.getState();
    expect(state.roomId).toBeNull();
    expect(state.connected).toBe(false);
    expect(state.encryptedMessages).toEqual([]);
    expect(state.decryptedMessages).toEqual([]);
  });

  it('stores room, peer key and connection state', () => {
    const state = useChatStore.getState();
    state.setRoomInfo('room-1', 'user-1');
    state.setPeerKey('public-key', 'salt');
    state.setConnected(true);

    expect(useChatStore.getState().roomId).toBe('room-1');
    expect(useChatStore.getState().userId).toBe('user-1');
    expect(useChatStore.getState().peerPublicKey).toBe('public-key');
    expect(useChatStore.getState().peerSalt).toBe('salt');
    expect(useChatStore.getState().connected).toBe(true);
  });

  it('appends encrypted and decrypted messages in order', () => {
    const state = useChatStore.getState();
    state.addEncryptedMessage({
      id: 'a',
      encryptedData: 'cipher-a',
      fromMe: false,
      timestamp: 1,
    });
    state.addDecryptedMessage({
      id: 'b',
      content: 'hello',
      isImage: false,
      fromMe: true,
      timestamp: 2,
    });

    expect(useChatStore.getState().encryptedMessages.map((m) => m.id)).toEqual(['a']);
    expect(useChatStore.getState().decryptedMessages.map((m) => m.id)).toEqual(['b']);
  });

  it('reset clears all state', () => {
    const state = useChatStore.getState();
    state.setRoomInfo('room-1', 'user-1');
    state.setError('boom');
    state.reset();

    const reset = useChatStore.getState();
    expect(reset.roomId).toBeNull();
    expect(reset.error).toBeNull();
    expect(reset.encryptedMessages).toEqual([]);
  });
});
