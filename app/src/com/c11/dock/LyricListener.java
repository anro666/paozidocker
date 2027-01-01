package com.c11.dock;

import android.content.ComponentName;
import android.service.notification.NotificationListenerService;

/**
 * 只为了拿到「读取正在播放的音乐」的资格：
 * 系统要求应用持有通知使用权，才能通过 MediaSessionManager.getActiveSessions 看别的应用的会话。
 * 不读通知内容，只在连上/断开时通知 LyricService 重新挂监听。
 */
public class LyricListener extends NotificationListenerService {

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        LyricService.onNotificationAccessChanged();
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        try {
            // 被系统解绑后主动求重连
            requestRebind(new ComponentName(this, LyricListener.class));
        } catch (Throwable ignored) {
        }
    }
}
