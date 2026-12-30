package cn.crossdesk.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/** Foreground fallback for a user-started RTC session when native PiP is unavailable. */
public final class RemoteSessionService extends Service {
    private static final String CHANNEL = "remote_connection";
    private static final String STOP = "cn.crossdesk.mobile.STOP_REMOTE_SESSION";
    private static final String STOP_SSH = "cn.crossdesk.mobile.STOP_SSH_KEEPALIVE";
    private static final int NOTIFICATION = 41;
    private static BackgroundSession current;
    private static boolean sshKeepAlive;
    private static RemoteSessionService running;
    private BackgroundSession owned;
    private PowerManager.WakeLock wakeLock;

    static BackgroundSession current() { return current; }
    static boolean retain(Context context, BackgroundSession value) {
        if (value.ended || value.session.isClosed()) return false;
        if (current == value) return true;
        if (current != null) return false;
        current = value;
        try {
            context.startForegroundService(new Intent(context, RemoteSessionService.class).putExtra("session", value.token));
            return true;
        } catch (RuntimeException error) {
            current = null;
            Log.w("CrossDesk", "Background session service could not start", error);
            return false;
        }
    }
    static void release(Context context, BackgroundSession value) {
        if (current != value) return;
        current = null;
        if (sshKeepAlive && running != null) {
            running.owned = null;
            running.update();
            return;
        }
        if (running != null) running.releaseWakeLock();
        context.stopService(new Intent(context, RemoteSessionService.class));
    }
    static boolean retainSsh(Context context) {
        if (sshKeepAlive) return true;
        sshKeepAlive = true;
        if (current != null) {
            if (running != null) running.update();
            return true;
        }
        try {
            context.startForegroundService(new Intent(context, RemoteSessionService.class).putExtra("ssh", true));
            return true;
        } catch (RuntimeException error) {
            sshKeepAlive = false;
            Log.w("CrossDesk", "SSH keep-alive service could not start", error);
            return false;
        }
    }
    static void releaseSsh(Context context) {
        if (!sshKeepAlive) return;
        sshKeepAlive = false;
        if (current != null) {
            if (running != null) running.update();
            return;
        }
        if (running != null) running.releaseWakeLock();
        context.stopService(new Intent(context, RemoteSessionService.class));
    }
    static void refresh(BackgroundSession value) {
        if (current == value && running != null && running.owned == value) running.update();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onCreate() {
        super.onCreate(); running = this;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, L10n.tr("远程连接"), NotificationManager.IMPORTANCE_LOW));
        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CrossDesk:RemoteSession");
        wakeLock.setReferenceCounted(false);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP_SSH.equals(intent.getAction())) {
            sshKeepAlive = false;
            if (current == null || current.ended || current.session.isClosed()) {
                releaseWakeLock();
                stopSelf(startId);
            } else {
                update();
            }
            return START_NOT_STICKY;
        }
        BackgroundSession value = current;
        boolean hasP2p = value != null && !value.ended && !value.session.isClosed();
        if (!hasP2p && !sshKeepAlive) { stopSelf(startId); return START_NOT_STICKY; }
        if (hasP2p) {
            if (intent != null && STOP.equals(intent.getAction()) && value.token.equals(intent.getStringExtra("session"))) {
                owned = value;
                value.finish(L10n.tr("已从通知断开远程连接"));
                if (!sshKeepAlive) stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (intent == null || (!value.token.equals(intent.getStringExtra("session")) && !intent.getBooleanExtra("ssh", false))) {
                return START_NOT_STICKY;
            }
            owned = value;
        } else {
            owned = null;
        }
        try {
            Notification notification = notification();
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NOTIFICATION, notification);
            update();
        } catch (RuntimeException error) {
            Log.w("CrossDesk", "Background session foreground promotion failed", error);
            if (hasP2p) {
                value.finish(L10n.tr("后台保活未能启动，请保持应用在前台后重新连接"));
            } else {
                sshKeepAlive = false;
                stopSelf(startId);
            }
        }
        return START_NOT_STICKY;
    }
    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean hasP2p = owned != null && !owned.ended;
        Intent stopIntent = hasP2p
                ? new Intent(this, RemoteSessionService.class).setAction(STOP)
                        .setData(android.net.Uri.parse("crossdesk-session:" + owned.token)).putExtra("session", owned.token)
                : new Intent(this, RemoteSessionService.class).setAction(STOP_SSH);
        PendingIntent stop = PendingIntent.getService(this, hasP2p ? 1 : 2, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String contentText;
        if (hasP2p) {
            if (owned.terminalOnly) {
                contentText = L10n.tr("远程终端正在后台运行，点按返回");
            } else {
                contentText = owned.background
                        ? L10n.tr("后台保持连接，点按返回远程桌面")
                        : L10n.tr("已启用后台保活，切换应用可继续保持连接");
            }
        } else {
            contentText = L10n.tr("SSH 终端 / 端口转发正在后台运行");
        }
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_remote_session)
                .setContentTitle(hasP2p ? L10n.tr("CrossDesk 远程连接") : L10n.tr("CrossDesk 终端保活"))
                .setContentText(contentText)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, L10n.tr("返回"), open).build())
                .addAction(new Notification.Action.Builder(null, hasP2p ? L10n.tr("断开") : L10n.tr("停止保活"), stop).build()).build();
    }
    @android.annotation.SuppressLint("WakelockTimeout") // Released on foreground return, disconnect, task removal and service destruction.
    private void update() {
        boolean hasP2p = owned != null && !owned.ended;
        if (!hasP2p && !sshKeepAlive) return;
        if ((hasP2p && owned.background) || sshKeepAlive) { if (!wakeLock.isHeld()) wakeLock.acquire(); }
        else releaseWakeLock();
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
    }
    private void releaseWakeLock() { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
    @Override public void onTaskRemoved(Intent rootIntent) {
        sshKeepAlive = false;
        if (current == owned && owned != null) owned.finish(L10n.tr("远程任务已关闭"));
        stopSelf();
    }
    @Override public void onDestroy() {
        if (running == this) running = null;
        sshKeepAlive = false;
        releaseWakeLock(); stopForeground(STOP_FOREGROUND_REMOVE);
        BackgroundSession value = owned;
        if (current == value && value != null) { current = null; value.finish(L10n.tr("后台连接服务已停止，请重新连接")); }
        super.onDestroy();
    }
}
