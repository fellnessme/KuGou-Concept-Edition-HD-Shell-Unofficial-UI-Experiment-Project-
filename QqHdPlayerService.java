package com.kugou.parallel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Foreground playback service for the QQ Music HD style shell.
 * Keeps a system MediaSession + MediaStyle notification alive so OPPO Fluid Cloud,
 * the status bar media tile and lock screen can control playback after the UI is gone.
 */
public final class QqHdPlayerService extends Service {
    static final String TAG = "KgQqHd";
    static final String CH_ID = "kg_hd_playback";
    static final int NOTI_ID = 771102;

    static final String ACTION_TOGGLE = "com.kugou.parallel.HD_TOGGLE";
    static final String ACTION_NEXT = "com.kugou.parallel.HD_NEXT";
    static final String ACTION_PREV = "com.kugou.parallel.HD_PREV";
    static final String ACTION_PAUSE = "com.kugou.parallel.HD_PAUSE";
    static final String ACTION_LYRIC_TOGGLE = "com.kugou.parallel.HD_LYRIC_TOGGLE";
    static final String ACTION_LYRIC_LOCK = "com.kugou.parallel.HD_LYRIC_LOCK";

    public interface Listener {
        void onPlayerState();
        void onPlayerError(String msg);
    }

    static volatile QqHdPlayerService inst;
    static Listener listener;
    static PendingReq pendingReq;

    static final class PendingReq {
        QqHdShell.Song song;
        ArrayList<QqHdShell.Song> queue;
        int index;
        long startPosMs;
    }

    final Handler main = new Handler(Looper.getMainLooper());
    final ArrayList<QqHdShell.Song> queue = new ArrayList<QqHdShell.Song>();
    int queueIndex = -1;
    QqHdShell.Song current;
    MediaPlayer mp;
    boolean preparing, playing;
    long durationMs, positionMs, positionAt;
    int requestSeq;
    String currentQuality = "";
    Bitmap currentArt;
    MediaSession session;
    AudioManager audioManager;
    AudioFocusRequest focusRequest;
    AudioManager.OnAudioFocusChangeListener focusListener;
    boolean resumeOnFocusGain;
    boolean foregroundStarted;
    String statusLyric = "";
    // Desktop lyric floating overlay (QQ Music style)
    View desktopLyricView, desktopPanelView;
    WindowManager desktopWm;
    WindowManager.LayoutParams desktopLp;
    TextView desktopLyricMain, desktopLyricNext, desktopLyricHandle;
    int desktopW, desktopH;
    TextView[] desktopPanelSwatches;
    TextView desktopPanelPreview;
    String[] lyricLines;
    long[] lyricTimes;
    int desktopLyricIdx = -2;
    String desktopLineShown = "";
    boolean desktopTickerOn;
    final Runnable desktopTicker = new Runnable() {
        public void run() {
            if (desktopLyricView == null) { desktopTickerOn = false; return; }
            updateDesktopLyricLine(false);
            main.postDelayed(this, 250);
        }
    };

    public QqHdPlayerService() { }

    // =============================================================
    //  Static entry points used by the shell
    // =============================================================
    static void setListener(Listener l) {
        listener = l;
    }

    static void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    static void requestPlay(Context ctx, QqHdShell.Song song, List<QqHdShell.Song> from, int index, long startPosMs) {
        if (ctx == null || song == null) return;
        PendingReq r = new PendingReq();
        r.song = song;
        r.queue = new ArrayList<QqHdShell.Song>();
        if (from != null) {
            for (int i = 0; i < from.size(); i++) {
                QqHdShell.Song x = from.get(i);
                if (x != null) r.queue.add(x);
            }
        }
        if (r.queue.isEmpty()) r.queue.add(song);
        r.index = index >= 0 && index < r.queue.size() ? index : -1;
        r.startPosMs = startPosMs;
        pendingReq = r;
        try {
            Intent it = new Intent(ctx, QqHdPlayerService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(it);
            else ctx.startService(it);
        } catch (Throwable t) {
            Log.w(TAG, "start service fail", t);
            if (inst != null) {
                inst.pendingFromStatic();
            }
        }
    }

    void pendingFromStatic() {
        PendingReq r = pendingReq;
        pendingReq = null;
        if (r != null) startSong(r.song, r.queue, r.index, r.startPosMs);
    }

    // =============================================================
    //  Service lifecycle
    // =============================================================
    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        try {
            createChannel();
            initSession();
            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            focusListener = new AudioManager.OnAudioFocusChangeListener() {
                public void onAudioFocusChange(final int f) {
                    main.post(new Runnable() {
                        public void run() { onFocus(f); }
                    });
                }
            };
        } catch (Throwable t) {
            Log.w(TAG, "service create fail", t);
        }
        Log.i(TAG, "service created");
    }

    // =============================================================
    //  Desktop lyric floating overlay (QQ Music style)
    // =============================================================
    int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    boolean canDrawOverlay() {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        } catch (Throwable t) {
            return false;
        }
    }

    int overlayWindowType() {
        return Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    void startDesktopTicker() {
        if (desktopTickerOn) return;
        desktopTickerOn = true;
        main.removeCallbacks(desktopTicker);
        main.postDelayed(desktopTicker, 180);
    }

    void syncDesktopLyric() {
        try {
            boolean on = QqHdShell.readStatusLyric(this);
            boolean can = canDrawOverlay();
            if (on && can && current != null) {
                ensureDesktopLyricView();
                if (desktopLyricView != null) {
                    applyDesktopLyricStyle();
                    updateDesktopLyricLock();
                    updateDesktopLyricLine(true);
                    startDesktopTicker();
                }
            } else {
                removeDesktopLyricView();
            }
        } catch (Throwable t) {
            Log.w(TAG, "syncDesktopLyric fail", t);
        }
    }

    void setDesktopLyrics(String[] lines, long[] times) {
        if (lines == lyricLines && times == lyricTimes) return;
        lyricLines = lines;
        lyricTimes = times;
        desktopLyricIdx = -2;
        desktopLineShown = "";
        updateDesktopLyricLine(true);
    }

    int desktopLyricIndex() {
        if (lyricLines == null || lyricTimes == null || lyricLines.length == 0) return -1;
        int n = Math.min(lyricLines.length, lyricTimes.length);
        long pos = currentPos() + ParallelManager.Lyrics.OFFSET_MS;
        int lo = 0, hi = n - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lyricTimes[mid] <= pos) {
                ans = mid;
                lo = mid + 1;
            } else hi = mid - 1;
        }
        return ans;
    }

    void updateDesktopLyricLine(boolean force) {
        if (desktopLyricView == null || desktopLyricMain == null) return;
        if (lyricLines == null || lyricTimes == null || lyricLines.length == 0) {
            String t = preparing ? "\u6b63\u5728\u52a0\u8f7d\u6b4c\u8bcd\u2026" : "\u6682\u65e0\u6b4c\u8bcd";
            if (current != null) {
                t = current.title + " - " + current.artist;
                if (preparing) t = t + " \u00b7 \u6b63\u5728\u52a0\u8f7d\u6b4c\u8bcd\u2026";
            }
            if (force || !t.equals(desktopLineShown)) {
                desktopLineShown = t;
                desktopLyricMain.setText(t);
                if (desktopLyricNext != null) desktopLyricNext.setText("");
            }
            return;
        }
        int idx = desktopLyricIndex();
        String mainLine = (idx >= 0 && idx < lyricLines.length) ? lyricLines[idx] : "";
        if (TextUtils.isEmpty(mainLine) && current != null) mainLine = current.title + " - " + current.artist;
        String nextLine = (idx >= 0 && idx + 1 < lyricLines.length) ? lyricLines[idx + 1] : "";
        if (nextLine == null) nextLine = "";
        if (force || idx != desktopLyricIdx || !mainLine.equals(desktopLineShown)) {
            boolean changed = !mainLine.equals(desktopLineShown);
            desktopLyricIdx = idx;
            desktopLineShown = mainLine;
            desktopLyricMain.setText(mainLine);
            if (desktopLyricNext != null) desktopLyricNext.setText(nextLine);
            if (changed) {
                desktopLyricMain.setAlpha(0f);
                desktopLyricMain.setTranslationY(dp(7));
                desktopLyricMain.animate().alpha(1f).translationY(0f).setDuration(220).start();
            } else {
                desktopLyricMain.setAlpha(1f);
                desktopLyricMain.setTranslationY(0f);
            }
        } else if (desktopLyricNext != null && !nextLine.contentEquals(desktopLyricNext.getText())) {
            desktopLyricNext.setText(nextLine);
        }
    }

    void saveDesktopLyricGeometry() {
        if (desktopLp == null) return;
        try {
            getSharedPreferences(QqHdShell.HD_PREF, MODE_PRIVATE).edit()
                    .putInt("desktop_lyric_w", desktopW)
                    .putInt("desktop_lyric_h", desktopH)
                    .putInt("desktop_lyric_x", desktopLp.x)
                    .putInt("desktop_lyric_y", desktopLp.y).apply();
        } catch (Throwable ignore) { }
    }

    void applyDesktopLyricSize() {
        if (desktopLyricView == null || desktopLp == null || desktopWm == null) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int minW = dp(320), minH = dp(96);
        int maxW = Math.max(minW, sw);
        int maxH = Math.max(minH, (int) (sh * 0.62f));
        if (desktopW <= 0) desktopW = Math.min(dp(860), (int) (sw * 0.86f));
        if (desktopH <= 0) desktopH = dp(200);
        desktopW = Math.max(minW, Math.min(maxW, desktopW));
        desktopH = Math.max(minH, Math.min(maxH, desktopH));
        desktopLp.width = desktopW;
        desktopLp.height = desktopH;
        int maxX = Math.max(0, sw - desktopW);
        int maxY = Math.max(0, sh - desktopH);
        desktopLp.x = Math.max(0, Math.min(maxX, desktopLp.x));
        desktopLp.y = Math.max(0, Math.min(maxY, desktopLp.y));

        float scale = desktopH / (float) dp(200);
        scale = Math.max(0.55f, Math.min(2.4f, scale));
        int innerW = Math.max(dp(80), desktopW - dp(40));
        if (desktopLyricMain != null) {
            desktopLyricMain.setTextSize(36f * scale);
            desktopLyricMain.setMaxWidth(innerW);
            desktopLyricMain.setShadowLayer(Math.max(dp(4), dp(8) * scale), 0, Math.max(dp(1), dp(2) * scale), 0xDD000000);
        }
        if (desktopLyricNext != null) {
            desktopLyricNext.setTextSize(20f * scale);
            desktopLyricNext.setMaxWidth(innerW);
            desktopLyricNext.setShadowLayer(Math.max(dp(3), dp(5) * scale), 0, Math.max(dp(1), dp(1.5f) * scale), 0xCC000000);
        }
        if (desktopLyricHandle != null) {
            int hs = Math.max(dp(44), Math.min(dp(72), (int) (desktopH * 0.28f)));
            ViewGroup.LayoutParams hlp = desktopLyricHandle.getLayoutParams();
            if (hlp != null) {
                hlp.width = hs;
                hlp.height = hs;
                desktopLyricHandle.setLayoutParams(hlp);
            }
            desktopLyricHandle.setTextSize(Math.max(14f, 20f * scale));
        }
        try { desktopWm.updateViewLayout(desktopLyricView, desktopLp); } catch (Throwable ignore) { }
    }

    void ensureDesktopLyricView() {
        if (desktopLyricView != null || !canDrawOverlay()) return;
        try {
            if (desktopWm == null) desktopWm = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (desktopWm == null) return;
            final int sw = getResources().getDisplayMetrics().widthPixels;
            final int sh = getResources().getDisplayMetrics().heightPixels;
            final FrameLayout root = new FrameLayout(this);
            root.setPadding(dp(20), dp(8), dp(20), dp(10));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            desktopLyricMain = new TextView(this);
            desktopLyricMain.setTextSize(36f);
            desktopLyricMain.setTextColor(QqHdShell.readDanmakuColor(this));
            desktopLyricMain.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            desktopLyricMain.setGravity(Gravity.CENTER);
            desktopLyricMain.setSingleLine(true);
            desktopLyricMain.setEllipsize(TextUtils.TruncateAt.END);
            desktopLyricNext = new TextView(this);
            desktopLyricNext.setTextSize(20f);
            desktopLyricNext.setGravity(Gravity.CENTER);
            desktopLyricNext.setSingleLine(true);
            desktopLyricNext.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = dp(3);
            box.addView(desktopLyricMain, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            box.addView(desktopLyricNext, nlp);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.CENTER;
            root.addView(box, blp);

            // Resize handle at bottom-right (visible only when unlocked)
            desktopLyricHandle = new TextView(this);
            desktopLyricHandle.setText("\u25E2");
            desktopLyricHandle.setTextSize(20f);
            desktopLyricHandle.setTextColor(0x99FFFFFF);
            desktopLyricHandle.setGravity(Gravity.BOTTOM | Gravity.END);
            desktopLyricHandle.setPadding(0, 0, dp(4), dp(1));
            desktopLyricHandle.setShadowLayer(dp(3), 0, 0, 0xCC000000);
            FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(52), dp(52));
            hlp.gravity = Gravity.BOTTOM | Gravity.END;
            root.addView(desktopLyricHandle, hlp);
            desktopLyricHandle.setOnTouchListener(new View.OnTouchListener() {
                float downRawX, downRawY;
                int startW, startH;
                public boolean onTouch(View v, MotionEvent ev) {
                    if (desktopLp == null) return false;
                    int a = ev.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startW = desktopW;
                        startH = desktopH;
                        return true;
                    }
                    if (a == MotionEvent.ACTION_MOVE) {
                        int nw = startW + (int) (ev.getRawX() - downRawX);
                        int nh = startH + (int) (ev.getRawY() - downRawY);
                        desktopW = nw;
                        desktopH = nh;
                        applyDesktopLyricSize();
                        return true;
                    }
                    if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        saveDesktopLyricGeometry();
                        return true;
                    }
                    return false;
                }
            });

            final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(MotionEvent e) { return true; }
                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) { return true; }
                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    showDesktopPanel();
                    return true;
                }
            });
            root.setOnTouchListener(new View.OnTouchListener() {
                float downRawX, downRawY;
                int startX, startY;
                boolean moved;
                public boolean onTouch(View v, MotionEvent ev) {
                    if (desktopLp == null) return false;
                    int a = ev.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startX = desktopLp.x;
                        startY = desktopLp.y;
                        moved = false;
                        gd.onTouchEvent(ev);
                        return true;
                    }
                    if (a == MotionEvent.ACTION_MOVE) {
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (!moved && dx * dx + dy * dy > dp(10) * dp(10)) moved = true;
                        if (moved) {
                            int nx = startX + (int) dx;
                            int ny = startY + (int) dy;
                            int maxX = Math.max(0, sw - desktopW);
                            int maxY = Math.max(0, sh - desktopH);
                            nx = Math.max(0, Math.min(maxX, nx));
                            ny = Math.max(0, Math.min(maxY, ny));
                            desktopLp.x = nx;
                            desktopLp.y = ny;
                            try { desktopWm.updateViewLayout(desktopLyricView, desktopLp); } catch (Throwable ignore) { }
                        }
                        return true;
                    }
                    if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        gd.onTouchEvent(ev);
                        if (moved) {
                            moved = false;
                            saveDesktopLyricGeometry();
                        }
                        return true;
                    }
                    return false;
                }
            });
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.type = overlayWindowType();
            lp.format = PixelFormat.TRANSLUCENT;
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            lp.gravity = Gravity.TOP | Gravity.START;
            try {
                SharedPreferences sp = getSharedPreferences(QqHdShell.HD_PREF, MODE_PRIVATE);
                boolean hadSize = sp.contains("desktop_lyric_w");
                desktopW = sp.getInt("desktop_lyric_w", Math.min(dp(860), (int) (sw * 0.86f)));
                desktopH = sp.getInt("desktop_lyric_h", dp(200));
                desktopH = Math.max(dp(96), Math.min((int) (sh * 0.62f), desktopH));
                desktopW = Math.max(dp(320), Math.min(sw, desktopW));
                if (hadSize) {
                    lp.x = sp.getInt("desktop_lyric_x", 0);
                    lp.y = sp.getInt("desktop_lyric_y", dp(84));
                } else {
                    lp.x = Math.max(0, (sw - desktopW) / 2);
                    lp.y = dp(84);
                }
            } catch (Throwable ignore) {
                desktopW = Math.min(dp(860), (int) (sw * 0.86f));
                desktopH = dp(200);
                lp.x = Math.max(0, (sw - desktopW) / 2);
                lp.y = dp(84);
            }
            desktopLp = lp;
            desktopWm.addView(root, lp);
            desktopLyricView = root;
            applyDesktopLyricStyle();
            applyDesktopLyricSize();
            updateDesktopLyricLock();
            updateDesktopLyricLine(true);
            saveDesktopLyricGeometry();
        } catch (Throwable t) {
            Log.w(TAG, "desktopLyric add fail", t);
            desktopLyricView = null;
        }
    }

    void applyDesktopLyricStyle() {
        int color = QqHdShell.readDanmakuColor(this);
        if (desktopLyricMain != null) desktopLyricMain.setTextColor(color);
        if (desktopLyricNext != null) desktopLyricNext.setTextColor((color & 0x00FFFFFF) | 0xAA000000);
        boolean locked = QqHdShell.readStatusLyricLock(this);
        if (desktopLyricView != null) {
            if (locked) {
                desktopLyricView.setBackground(null);
            } else {
                GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0xA6000000, 0x77000000});
                bg.setCornerRadius(dp(24));
                bg.setStroke(dp(1), 0x33FFFFFF);
                desktopLyricView.setBackground(bg);
            }
        }
        if (desktopLyricHandle != null) {
            desktopLyricHandle.setVisibility(locked ? View.GONE : View.VISIBLE);
        }
        if (desktopPanelView != null) refreshDesktopPanelSwatches();
    }

    void updateDesktopLyricLock() {
        if (desktopLyricView == null || desktopLp == null || desktopWm == null) return;
        boolean locked = QqHdShell.readStatusLyricLock(this);
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (locked) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (desktopLp.flags != flags) {
            desktopLp.flags = flags;
            try { desktopWm.updateViewLayout(desktopLyricView, desktopLp); } catch (Throwable ignore) { }
        }
        applyDesktopLyricStyle();
    }

    void removeDesktopLyricView() {
        dismissDesktopPanel();
        main.removeCallbacks(desktopTicker);
        desktopTickerOn = false;
        if (desktopLyricView != null && desktopWm != null) {
            try { desktopWm.removeView(desktopLyricView); } catch (Throwable ignore) { }
        }
        desktopLyricView = null;
        desktopLyricMain = null;
        desktopLyricNext = null;
        desktopLyricHandle = null;
        desktopLp = null;
        desktopLineShown = "";
        desktopLyricIdx = -2;
    }

    void svcPill(TextView v, boolean active) {
        if (v == null) return;
        int accent = QqHdShell.themeColor(this, QqHdShell.readTheme(this));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{active ? (accent & 0x00FFFFFF) | 0x66000000 : 0x33FFFFFF,
                        active ? (accent & 0x00FFFFFF) | 0x33000000 : 0x16FFFFFF});
        g.setCornerRadius(dp(15));
        g.setStroke(dp(1), active ? (accent & 0x00FFFFFF) | 0xCC000000 : 0x3DFFFFFF);
        v.setBackground(g);
    }

    int[] desktopPalette() {
        int accent = QqHdShell.themeColor(this, QqHdShell.readTheme(this));
        int inv = Color.rgb(255 - Color.red(accent), 255 - Color.green(accent), 255 - Color.blue(accent));
        int contrast = ParallelManager.blend(inv, 0xFFFFFFFF, 0.22f);
        return new int[]{
                0xFFFFFFFF, 0xFFFF6B9A, 0xFFFF5A5A, 0xFFFFA24C, 0xFFFFE066,
                0xFF7CF0C0, 0xFF5CE1E6, 0xFF6EA8FF, 0xFFB68CFF, contrast | 0xFF000000
        };
    }

    void refreshDesktopPanelSwatches() {
        if (desktopPanelSwatches == null) return;
        int[] palette = desktopPalette();
        int sel = QqHdShell.readDanmakuColor(this);
        for (int i = 0; i < desktopPanelSwatches.length && i < palette.length; i++) {
            TextView dot = desktopPanelSwatches[i];
            if (dot == null) continue;
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(palette[i]);
            boolean isSel = palette[i] == sel;
            g.setStroke(dp(isSel ? 3 : 1), isSel ? 0xFFFFFFFF : 0x55FFFFFF);
            dot.setBackground(g);
            dot.setText(isSel ? "\u2713" : "");
            dot.setTextColor(palette[i] == 0xFFFFFFFF ? 0xFF101216 : 0xFFFFFFFF);
        }
        if (desktopPanelPreview != null) desktopPanelPreview.setTextColor(sel);
    }

    TextView panelText(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    void dismissDesktopPanel() {
        if (desktopPanelView != null && desktopWm != null) {
            try { desktopWm.removeView(desktopPanelView); } catch (Throwable ignore) { }
        }
        desktopPanelView = null;
        desktopPanelSwatches = null;
        desktopPanelPreview = null;
    }

    void showDesktopPanel() {
        try {
            if (!canDrawOverlay()) return;
            dismissDesktopPanel();
            if (desktopWm == null) desktopWm = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (desktopWm == null) return;
            int accent = QqHdShell.themeColor(this, QqHdShell.readTheme(this));
            FrameLayout root = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xF2171B22, 0xF50E1116});
            bg.setCornerRadius(dp(22));
            bg.setStroke(dp(1), 0x44FFFFFF);
            root.setBackground(bg);
            root.setPadding(dp(24), dp(18), dp(24), dp(16));
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setMinimumWidth(dp(480));

            panel.addView(panelText("\u684c\u9762\u6b4c\u8bcd", 18f, 0xFFF3F5F7, true));
            TextView sub = panelText("\u53cc\u51fb\u60ac\u6d6e\u6b4c\u8bcd\u53ef\u6253\u5f00\u6b64\u9762\u677f \u00b7 \u989c\u8272\u5373\u65f6\u751f\u6548", 12.5f, 0xFF9BA2AE, false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(6); slp.bottomMargin = dp(14);
            panel.addView(sub, slp);

            // on/off row
            boolean curOn = QqHdShell.readStatusLyric(this);
            boolean curLock = QqHdShell.readStatusLyricLock(this);
            LinearLayout onRow = new LinearLayout(this);
            onRow.setOrientation(LinearLayout.HORIZONTAL);
            onRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView onLabel = panelText("\u6b4c\u8bcd", 13f, 0xCCFFFFFF, true);
            onRow.addView(onLabel, new LinearLayout.LayoutParams(dp(66), ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView onBtn = panelText("\u5f00\u542f", 13f, 0xFFFFFFFF, true);
            onBtn.setGravity(Gravity.CENTER);
            onBtn.setPadding(dp(20), dp(8), dp(20), dp(8));
            svcPill(onBtn, curOn);
            final TextView offBtn = panelText("\u5173\u95ed", 13f, 0xFFFFFFFF, true);
            offBtn.setGravity(Gravity.CENTER);
            offBtn.setPadding(dp(20), dp(8), dp(20), dp(8));
            svcPill(offBtn, !curOn);
            onBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    QqHdShell.saveStatusLyric(QqHdPlayerService.this, true);
                    svcPill(onBtn, true);
                    svcPill(offBtn, false);
                    syncDesktopLyric();
                    updateNotification();
                }
            });
            offBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    QqHdShell.saveStatusLyric(QqHdPlayerService.this, false);
                    updateNotification();
                    removeDesktopLyricView();
                }
            });
            onRow.addView(onBtn);
            LinearLayout.LayoutParams o2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            o2.leftMargin = dp(8);
            onRow.addView(offBtn, o2);
            panel.addView(onRow);
            LinearLayout.LayoutParams rowGap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
            panel.addView(new View(this), rowGap);

            LinearLayout lockRow = new LinearLayout(this);
            lockRow.setOrientation(LinearLayout.HORIZONTAL);
            lockRow.setGravity(Gravity.CENTER_VERTICAL);
            lockRow.addView(panelText("\u684c\u9762\u9501\u5b9a", 13f, 0xCCFFFFFF, true), new LinearLayout.LayoutParams(dp(66), ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView lockBtn = panelText("\u9501\u5b9a", 13f, 0xFFFFFFFF, true);
            lockBtn.setGravity(Gravity.CENTER);
            lockBtn.setPadding(dp(20), dp(8), dp(20), dp(8));
            svcPill(lockBtn, curLock);
            final TextView unlockBtn = panelText("\u89e3\u9501", 13f, 0xFFFFFFFF, true);
            unlockBtn.setGravity(Gravity.CENTER);
            unlockBtn.setPadding(dp(20), dp(8), dp(20), dp(8));
            svcPill(unlockBtn, !curLock);
            lockBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    QqHdShell.saveStatusLyricLock(QqHdPlayerService.this, true);
                    svcPill(lockBtn, true);
                    svcPill(unlockBtn, false);
                    updateDesktopLyricLock();
                    updateNotification();
                }
            });
            unlockBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    QqHdShell.saveStatusLyricLock(QqHdPlayerService.this, false);
                    svcPill(lockBtn, false);
                    svcPill(unlockBtn, true);
                    updateDesktopLyricLock();
                    updateNotification();
                }
            });
            lockRow.addView(lockBtn);
            LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l2.leftMargin = dp(8);
            lockRow.addView(unlockBtn, l2);
            panel.addView(lockRow);

            TextView colorLabel = panelText("\u6b4c\u8bcd\u989c\u8272", 13f, 0xCCFFFFFF, true);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(14); clp.bottomMargin = dp(8);
            panel.addView(colorLabel, clp);

            final int[] palette = desktopPalette();
            desktopPanelSwatches = new TextView[palette.length];
            LinearLayout swRow = new LinearLayout(this);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            swRow.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < palette.length; i++) {
                final int idx = i;
                final TextView dot = panelText("", 13f, 0xFFFFFFFF, true);
                dot.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(38), dp(38));
                dlp.rightMargin = dp(8);
                swRow.addView(dot, dlp);
                desktopPanelSwatches[i] = dot;
                dot.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        QqHdShell.saveDanmakuColor(QqHdPlayerService.this, palette[idx]);
                        applyDesktopLyricStyle();
                    }
                });
            }
            panel.addView(swRow);

            desktopPanelPreview = panelText("\u684c\u9762\u6b4c\u8bcd\u9884\u89c8\uff1a\u8fd9\u9996\u6b4c\u771f\u597d\u542c", 15f, QqHdShell.readDanmakuColor(this), true);
            desktopPanelPreview.setGravity(Gravity.CENTER);
            desktopPanelPreview.setPadding(dp(12), dp(11), dp(12), dp(11));
            desktopPanelPreview.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            GradientDrawable prevBg = new GradientDrawable();
            prevBg.setColor(0x33000000);
            prevBg.setCornerRadius(dp(14));
            desktopPanelPreview.setBackground(prevBg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.topMargin = dp(12); plp.bottomMargin = dp(14);
            panel.addView(desktopPanelPreview, plp);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.RIGHT);
            TextView done = panelText("\u5b8c\u6210", 13.5f, 0xFFFFFFFF, true);
            done.setPadding(dp(26), dp(10), dp(26), dp(10));
            GradientDrawable dg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{(accent & 0x00FFFFFF) | 0xDD000000, (accent & 0x00FFFFFF) | 0x88000000});
            dg.setCornerRadius(dp(16));
            dg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0xFF000000);
            done.setBackground(dg);
            done.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { dismissDesktopPanel(); }
            });
            btnRow.addView(done);
            panel.addView(btnRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            root.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            WindowManager.LayoutParams plp2 = new WindowManager.LayoutParams();
            plp2.width = WindowManager.LayoutParams.WRAP_CONTENT;
            plp2.height = WindowManager.LayoutParams.WRAP_CONTENT;
            plp2.type = overlayWindowType();
            plp2.format = PixelFormat.TRANSLUCENT;
            plp2.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            plp2.gravity = Gravity.CENTER;
            desktopPanelView = root;
            desktopWm.addView(root, plp2);
            refreshDesktopPanelSwatches();
        } catch (Throwable t) {
            Log.w(TAG, "desktop panel fail", t);
            desktopPanelView = null;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            foregroundStarted = true;
            startForegroundCompat(buildNotification());
            PendingReq r = pendingReq;
            pendingReq = null;
            if (r != null) {
                startSong(r.song, r.queue, r.index, r.startPosMs);
            } else if (intent != null && intent.getAction() != null) {
                String a = intent.getAction();
                if (ACTION_TOGGLE.equals(a)) toggleInternal();
                else if (ACTION_NEXT.equals(a)) nextInternal();
                else if (ACTION_PREV.equals(a)) prevInternal();
                else if (ACTION_PAUSE.equals(a)) pauseInternal(true);
                else if (ACTION_LYRIC_TOGGLE.equals(a)) {
                    boolean on = !QqHdShell.readStatusLyric(this);
                    QqHdShell.saveStatusLyric(this, on);
                } else if (ACTION_LYRIC_LOCK.equals(a)) {
                    QqHdShell.saveStatusLyricLock(this, !QqHdShell.readStatusLyricLock(this));
                }
                syncDesktopLyric();
                updateNotification();
            } else if (current == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
        } catch (Throwable t) {
            Log.w(TAG, "onStartCommand fail", t);
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "service destroy");
        requestSeq++;
        removeDesktopLyricView();
        releasePlayer();
        try {
            if (session != null) {
                session.setActive(false);
                session.release();
                session = null;
            }
        } catch (Throwable ignore) { }
        try {
            if (audioManager != null && focusRequest != null && Build.VERSION.SDK_INT >= 26) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            }
        } catch (Throwable ignore) { }
        if (inst == this) inst = null;
        super.onDestroy();
    }

    void startForegroundCompat(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTI_ID, n);
            }
        } catch (Throwable t) {
            Log.w(TAG, "startForeground typed fail", t);
            try { startForeground(NOTI_ID, n); } catch (Throwable t2) { Log.w(TAG, "startForeground fail", t2); }
        }
    }

    void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CH_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(CH_ID, "\u64ad\u653e\u63a7\u5236", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("\u9177\u72d7\u97f3\u4e50 HD \u64ad\u653e\u63a7\u5236\u4e0e\u6d41\u4f53\u4e91");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    // =============================================================
    //  MediaSession
    // =============================================================
    void initSession() {
        session = new MediaSession(this, "KgQqHdSession");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setSessionActivity(contentIntent());
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                main.post(new Runnable() { public void run() { resumeInternal(); } });
            }

            @Override
            public void onPause() {
                main.post(new Runnable() { public void run() { pauseInternal(true); } });
            }

            @Override
            public void onStop() {
                main.post(new Runnable() { public void run() { pauseInternal(true); } });
            }

            @Override
            public void onSkipToNext() {
                main.post(new Runnable() { public void run() { nextInternal(); } });
            }

            @Override
            public void onSkipToPrevious() {
                main.post(new Runnable() { public void run() { prevInternal(); } });
            }

            @Override
            public void onSeekTo(final long pos) {
                main.post(new Runnable() { public void run() { seekInternal(pos); } });
            }
        }, main);
        session.setActive(true);
    }

    void setPlaybackState(int state) {
        try {
            if (session == null) return;
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_SEEK_TO;
            PlaybackState.Builder b = new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, currentPos(), state == PlaybackState.STATE_PLAYING ? 1f : 0f, SystemClock.elapsedRealtime());
            session.setPlaybackState(b.build());
            session.setActive(true);
        } catch (Throwable t) {
            Log.w(TAG, "playback state fail", t);
        }
    }

    void updateMetadata(Bitmap art) {
        try {
            if (session == null) return;
            MediaMetadata.Builder b = new MediaMetadata.Builder();
            if (current != null) {
                b.putString(MediaMetadata.METADATA_KEY_TITLE, current.title);
                b.putString(MediaMetadata.METADATA_KEY_ARTIST, current.artist);
                if (!TextUtils.isEmpty(current.album)) b.putString(MediaMetadata.METADATA_KEY_ALBUM, current.album);
                b.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs > 0 ? durationMs : current.durationMs);
            }
            if (art != null) {
                b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
                b.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
            }
            session.setMetadata(b.build());
        } catch (Throwable t) {
            Log.w(TAG, "metadata fail", t);
        }
    }

    // =============================================================
    //  Notification (MediaStyle)
    // =============================================================
    PendingIntent contentIntent() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (launch == null) {
                launch = new Intent().setClassName(getPackageName(), "com.kugou.android.app.splash.SplashActivity");
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            return PendingIntent.getActivity(this, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        } catch (Throwable t) {
            return null;
        }
    }

    PendingIntent actionIntent(String action, int req) {
        Intent it = new Intent(this, QqHdPlayerService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        if (Build.VERSION.SDK_INT >= 26) return PendingIntent.getForegroundService(this, req, it, flags);
        return PendingIntent.getService(this, req, it, flags);
    }

    String notifTitle() {
        if (current != null) return current.title;
        return "\u9177\u72d7\u97f3\u4e50 HD";
    }

    String notifText() {
        if (current == null) return "\u51c6\u5907\u64ad\u653e\u2026";
        if (QqHdShell.readStatusLyric(this) && !preparing && !TextUtils.isEmpty(statusLyric)) return statusLyric;
        String t = current.artist;
        if (preparing) t = t + " \u00b7 \u6b63\u5728\u52a0\u8f7d\u2026";
        else if (!TextUtils.isEmpty(currentQuality)) t = t + " \u00b7 " + QqHdShell.qualityLabel(currentQuality);
        return t;
    }

    void setStatusLyric(String line) {
        if (line == null) line = "";
        if (line.equals(statusLyric)) return;
        statusLyric = line;
        if (current != null && QqHdShell.readStatusLyric(this) && !preparing) updateNotification();
    }

    Notification buildNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CH_ID);
        else b = new Notification.Builder(this);
        int icon = getApplicationInfo().icon;
        if (icon == 0) icon = android.R.drawable.ic_media_play;
        boolean lyricOn = QqHdShell.readStatusLyric(this);
        boolean lyricLocked = QqHdShell.readStatusLyricLock(this);
        boolean showLyric = lyricOn && !preparing && current != null && !TextUtils.isEmpty(statusLyric);
        String sub = "\u9177\u72d7\u6982\u5ff5\u7248 \u00b7 HD";
        if (showLyric && current != null) {
            sub = current.artist;
            if (!TextUtils.isEmpty(currentQuality)) sub = sub + " \u00b7 " + QqHdShell.qualityLabel(currentQuality);
            if (lyricLocked) sub = sub + " \u00b7 \u5df2\u9501\u5b9a";
        } else if (lyricLocked) {
            sub = sub + " \u00b7 \u6b4c\u8bcd\u5df2\u9501\u5b9a";
        }
        b.setSmallIcon(icon)
                .setContentTitle(notifTitle())
                .setContentText(notifText())
                .setSubText(sub)
                .setShowWhen(false)
                .setOngoing(playing || preparing || lyricLocked)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT);
        if (currentArt != null) b.setLargeIcon(currentArt);
        PendingIntent ci = contentIntent();
        if (ci != null) b.setContentIntent(ci);

        Notification.Action prev = new Notification.Action.Builder(
                android.R.drawable.ic_media_previous, "\u4e0a\u4e00\u9996", actionIntent(ACTION_PREV, 11)).build();
        Notification.Action toggle = new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "\u6682\u505c" : "\u64ad\u653e", actionIntent(ACTION_TOGGLE, 12)).build();
        Notification.Action next = new Notification.Action.Builder(
                android.R.drawable.ic_media_next, "\u4e0b\u4e00\u9996", actionIntent(ACTION_NEXT, 13)).build();
        Notification.Action lyricAct = new Notification.Action.Builder(
                android.R.drawable.ic_menu_view, lyricOn ? "\u5173\u95ed\u6b4c\u8bcd" : "\u5f00\u542f\u6b4c\u8bcd", actionIntent(ACTION_LYRIC_TOGGLE, 14)).build();
        Notification.Action lockAct = new Notification.Action.Builder(
                android.R.drawable.ic_lock_idle_lock, lyricLocked ? "\u89e3\u9501\u6b4c\u8bcd" : "\u9501\u5b9a\u6b4c\u8bcd", actionIntent(ACTION_LYRIC_LOCK, 15)).build();
        b.addAction(prev).addAction(toggle).addAction(next).addAction(lyricAct).addAction(lockAct);

        if (session != null) {
            Notification.MediaStyle style = new Notification.MediaStyle();
            style.setMediaSession(session.getSessionToken());
            style.setShowActionsInCompactView(0, 1, 2);
            b.setStyle(style);
        }
        return b.build();
    }

    void updateNotification() {
        try {
            Notification n = buildNotification();
            if (!foregroundStarted) {
                foregroundStarted = true;
                startForegroundCompat(n);
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTI_ID, n);
        } catch (Throwable t) {
            Log.w(TAG, "notify fail", t);
        }
    }

    // =============================================================
    //  Playback
    // =============================================================
    void startSong(final QqHdShell.Song s, List<QqHdShell.Song> from, int index, long startPosMs) {
        if (s == null) return;
        statusLyric = "";
        lyricLines = null;
        lyricTimes = null;
        desktopLyricIdx = -2;
        desktopLineShown = "";
        // IMPORTANT: callers such as nextInternal()/prevInternal() pass this.queue itself.
        // Copy first, otherwise queue.clear() wipes the source list and collapses the queue.
        ArrayList<QqHdShell.Song> copy = new ArrayList<QqHdShell.Song>();
        if (from != null) {
            for (int i = 0; i < from.size(); i++) {
                QqHdShell.Song x = from.get(i);
                if (x != null) copy.add(x);
            }
        }
        current = s;
        queue.clear();
        queue.addAll(copy);
        if (queue.isEmpty()) queue.add(s);
        queueIndex = index >= 0 && index < queue.size() ? index : -1;
        if (queueIndex < 0) {
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i) == s) { queueIndex = i; break; }
            }
        }
        preparing = true;
        playing = false;
        durationMs = s.durationMs;
        positionMs = Math.max(0, startPosMs);
        positionAt = SystemClock.elapsedRealtime();
        currentQuality = "";
        currentArt = null;
        resumeOnFocusGain = false;
        final int seq = ++requestSeq;
        releasePlayer();
        updateMetadata(null);
        setPlaybackState(PlaybackState.STATE_BUFFERING);
        foregroundStarted = true;
        startForegroundCompat(buildNotification());
        syncDesktopLyric();
        if (listener != null) listener.onPlayerState();
        Log.i(TAG, "play request " + s.title + " - " + s.artist + " hash=" + s.hash);
        final long startMs = Math.max(0, startPosMs);
        new Thread(new Runnable() {
            public void run() {
                final QqHdShell.Account ac = QqHdShell.readAccount(QqHdPlayerService.this);
                final String mid = QqHdShell.deviceMid(QqHdPlayerService.this);
                String want = QqHdShell.readQuality(QqHdPlayerService.this);
                if (!ac.ok()) {
                    want = QqHdShell.Q_128;
                } else if (QqHdShell.Q_FLAC.equals(want) || QqHdShell.Q_HIRES.equals(want)) {
                    QqHdShell.VipInfo vi = QqHdShell.getVipCached(QqHdPlayerService.this, ac.uid);
                    if (vi == null) {
                        vi = QqHdShell.fetchVip(ac, mid);
                        if (vi != null) QqHdShell.saveVipCache(QqHdPlayerService.this, ac.uid, vi);
                    }
                    if (vi == null || !vi.active) want = QqHdShell.Q_320;
                }
                final QqHdShell.PlaySource src = QqHdShell.resolvePlaySource(s, ac, mid, want);
                final Bitmap art = loadArt(s.cover);
                final boolean logged = ac.ok();
                Log.i(TAG, "resolved " + s.title + " want=" + want + " used=" + src.quality
                        + " url=" + (TextUtils.isEmpty(src.url) ? "empty" : "ok") + " logged=" + logged);
                main.post(new Runnable() {
                    public void run() {
                        if (seq != requestSeq || current != s) return;
                        currentArt = art;
                        updateMetadata(art);
                        if (TextUtils.isEmpty(src.url)) {
                            preparing = false;
                            playing = false;
                            currentQuality = "";
                            setPlaybackState(PlaybackState.STATE_PAUSED);
                            updateNotification();
                            if (listener != null) {
                                listener.onPlayerError(logged
                                        ? "\u6682\u65e0\u53ef\u7528\u97f3\u6e90\uff0c\u53ef\u80fd\u9700\u91cd\u65b0\u767b\u5f55\u6216\u6362\u4e00\u9996"
                                        : "\u64ad\u653e\u5931\u8d25\uff1a\u8bf7\u5230\u300c\u6211\u7684\u300d\u767b\u5f55\u9177\u72d7\u8d26\u53f7\u540e\u91cd\u8bd5");
                            }
                            return;
                        }
                        currentQuality = src.quality;
                        updateNotification();
                        startStream(src.url, s, seq, startMs);
                    }
                });
            }
        }, "kg-url").start();
    }

    void startStream(final String url, final QqHdShell.Song s, final int seq, final long startMs) {
        try {
            final MediaPlayer p = new MediaPlayer();
            p.setAudioStreamType(AudioManager.STREAM_MUSIC);
            p.setDataSource(url);
            p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer m) {
                    if (seq != requestSeq || current != s) {
                        try { m.release(); } catch (Throwable ignore) { }
                        return;
                    }
                    preparing = false;
                    if (m.getDuration() > 0) durationMs = m.getDuration();
                    if (startMs > 0 && startMs < durationMs) {
                        try { m.seekTo((int) startMs); } catch (Throwable ignore) { }
                    }
                    requestAudioFocus();
                    try { m.start(); } catch (Throwable t) { Log.w(TAG, "start fail", t); }
                    playing = true;
                    positionAt = SystemClock.elapsedRealtime();
                    updateMetadata(currentArt);
                    setPlaybackState(PlaybackState.STATE_PLAYING);
                    updateNotification();
                    notifyState();
                    Log.i(TAG, "playing " + s.title + " quality=" + currentQuality + " dur=" + durationMs);
                }
            });
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer m) {
                    if (seq == requestSeq) nextInternal(true);
                }
            });
            p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer m, int what, int extra) {
                    if (seq == requestSeq) {
                        preparing = false;
                        playing = false;
                        Log.w(TAG, "stream error what=" + what + " extra=" + extra);
                        setPlaybackState(PlaybackState.STATE_PAUSED);
                        updateNotification();
                        notifyState();
                        if (listener != null) listener.onPlayerError("\u64ad\u653e\u5931\u8d25\uff0c\u5c1d\u8bd5\u5207\u6362\u5230\u4e0b\u4e00\u9996");
                    }
                    return true;
                }
            });
            mp = p;
            p.prepareAsync();
        } catch (Throwable t) {
            preparing = false;
            playing = false;
            Log.w(TAG, "stream fail", t);
            setPlaybackState(PlaybackState.STATE_PAUSED);
            updateNotification();
            notifyState();
            if (listener != null) listener.onPlayerError("\u64ad\u653e\u5931\u8d25");
        }
    }

    void releasePlayer() {
        MediaPlayer p = mp;
        mp = null;
        if (p != null) {
            try { p.reset(); } catch (Throwable ignore) { }
            try { p.release(); } catch (Throwable ignore) { }
        }
    }

    void notifyState() {
        if (listener != null) listener.onPlayerState();
    }

    void toggleInternal() {
        if (preparing) return;
        if (mp != null && playing) pauseInternal(true);
        else if (mp != null) resumeInternal();
        else if (current != null) startSong(current, queue, queueIndex, positionMs);
    }

    void pauseInternal(boolean user) {
        if (user) resumeOnFocusGain = false;
        Log.i(TAG, "pause user=" + user);
        if (mp != null) {
            try {
                if (mp.isPlaying()) {
                    positionMs = mp.getCurrentPosition();
                    positionAt = SystemClock.elapsedRealtime();
                    mp.pause();
                }
            } catch (Throwable ignore) { }
        }
        boolean was = playing;
        playing = false;
        if (was || user) {
            setPlaybackState(PlaybackState.STATE_PAUSED);
            updateNotification();
            notifyState();
        }
    }

    void resumeInternal() {
        if (preparing) return;
        if (mp != null) {
            requestAudioFocus();
            try {
                mp.start();
                playing = true;
                positionAt = SystemClock.elapsedRealtime();
            } catch (Throwable t) {
                Log.w(TAG, "resume fail", t);
            }
            setPlaybackState(PlaybackState.STATE_PLAYING);
            updateNotification();
            notifyState();
        } else if (current != null) {
            startSong(current, queue, queueIndex, positionMs);
        }
    }

    void seekInternal(long ms) {
        long d = durationMs > 0 ? durationMs : (current != null ? current.durationMs : 0);
        if (ms < 0) ms = 0;
        if (d > 0 && ms > d) ms = d;
        positionMs = ms;
        positionAt = SystemClock.elapsedRealtime();
        if (mp != null) {
            try { mp.seekTo((int) ms); } catch (Throwable ignore) { }
        }
        setPlaybackState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
        notifyState();
    }

    void nextInternal() {
        nextInternal(false);
    }

    void nextInternal(boolean auto) {
        if (queue.isEmpty()) return;
        String mode = QqHdShell.readPlayMode(this);
        if (auto && QqHdShell.MODE_SINGLE.equals(mode)) {
            startSong(current, queue, queueIndex, 0);
            return;
        }
        if (QqHdShell.MODE_SHUFFLE.equals(mode) && queue.size() > 1) {
            int ni = queueIndex;
            for (int guard = 0; guard < 12 && ni == queueIndex; guard++) {
                ni = new java.util.Random().nextInt(queue.size());
            }
            if (ni == queueIndex) ni = (queueIndex + 1) % queue.size();
            startSong(queue.get(ni), queue, ni, 0);
            return;
        }
        int ni = queueIndex + 1;
        if (ni < 0 || ni >= queue.size()) {
            if (auto) {
                // 顺序播放到最后一首自动停止
                preparing = false;
                playing = false;
                positionMs = durationMs;
                releasePlayer();
                setPlaybackState(PlaybackState.STATE_PAUSED);
                updateNotification();
                notifyState();
                return;
            }
            ni = 0;
        }
        startSong(queue.get(ni), queue, ni, 0);
    }

    void prevInternal() {
        if (queue.isEmpty()) return;
        String mode = QqHdShell.readPlayMode(this);
        if (QqHdShell.MODE_SHUFFLE.equals(mode) && queue.size() > 1) {
            int pi = queueIndex;
            for (int guard = 0; guard < 12 && pi == queueIndex; guard++) {
                pi = new java.util.Random().nextInt(queue.size());
            }
            if (pi == queueIndex) pi = (queueIndex - 1 + queue.size()) % queue.size();
            startSong(queue.get(pi), queue, pi, 0);
            return;
        }
        int pi = queueIndex - 1;
        if (pi < 0) pi = queue.size() - 1;
        startSong(queue.get(pi), queue, pi, 0);
    }

    void jumpInternal(int index) {
        if (queue.isEmpty() || index < 0 || index >= queue.size()) return;
        startSong(queue.get(index), queue, index, 0);
    }

    void removeFromQueue(int index) {
        if (index < 0 || index >= queue.size()) return;
        boolean wasCurrent = index == queueIndex;
        queue.remove(index);
        if (queueIndex > index) queueIndex--;
        if (queue.isEmpty()) {
            queueIndex = -1;
            current = null;
            preparing = false;
            playing = false;
            requestSeq++;
            releasePlayer();
            durationMs = 0;
            positionMs = 0;
            currentQuality = "";
            currentArt = null;
            try { if (session != null) session.setMetadata(null); } catch (Throwable ignore) { }
            setPlaybackState(PlaybackState.STATE_NONE);
            updateNotification();
            try { stopForeground(true); foregroundStarted = false; } catch (Throwable ignore) { }
            notifyState();
            return;
        }
        if (wasCurrent) {
            if (queueIndex >= queue.size()) queueIndex = 0;
            if (queueIndex < 0) queueIndex = 0;
            startSong(queue.get(queueIndex), queue, queueIndex, 0);
        } else {
            if (queueIndex < 0) queueIndex = 0;
            updateNotification();
            notifyState();
        }
    }

    long currentPos() {
        if (mp != null && playing) {
            try { return mp.getCurrentPosition(); } catch (Throwable ignore) { }
        }
        return positionMs;
    }

    long totalDur() {
        return durationMs;
    }

    boolean isPlayingUi() {
        return playing;
    }

    boolean isPreparingUi() {
        return preparing;
    }

    // =============================================================
    //  Audio focus
    // =============================================================
    void requestAudioFocus() {
        try {
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest == null) {
                    AudioAttributes aa = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build();
                    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(aa)
                            .setWillPauseWhenDucked(false)
                            .setOnAudioFocusChangeListener(focusListener)
                            .build();
                }
                audioManager.requestAudioFocus(focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Throwable ignore) { }
    }

    void onFocus(int f) {
        Log.i(TAG, "audioFocus change=" + f);
        if (f == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnFocusGain = false;
            pauseInternal(false);
        } else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            resumeOnFocusGain = playing;
            pauseInternal(false);
        } else if (f == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnFocusGain) {
                resumeOnFocusGain = false;
                resumeInternal();
            }
        }
    }

    // =============================================================
    //  Album art
    // =============================================================
    Bitmap loadArt(String u) {
        if (TextUtils.isEmpty(u)) return null;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(5000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Tablet)");
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 4 * 1024 * 1024) break;
                bo.write(buf, 0, n);
            }
            in.close();
            byte[] data = bo.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 1;
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (b != null && (b.getWidth() > 512 || b.getHeight() > 512)) {
                int w = b.getWidth(), h = b.getHeight();
                float s = 512f / Math.max(w, h);
                Bitmap sc = Bitmap.createScaledBitmap(b, Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)), true);
                if (sc != b) b.recycle();
                b = sc;
            }
            return b;
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Throwable ignore) { }
            }
        }
    }
}