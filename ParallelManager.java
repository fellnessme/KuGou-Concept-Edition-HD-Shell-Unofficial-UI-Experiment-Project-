package com.kugou.parallel;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Tablet landscape "parallel window" host injected into Kugou activities.
 * Left = original portrait content constrained to phone width.
 * Right = theme color panel / self-drawn player page.
 */
public final class ParallelManager {
    static final String TAG = "KgParallel";
    static final String PREFS = "kg_parallel_cfg";
    static final String KEY_COLOR = "pane_color";

    // index 0 = follow system, 1.. = subtle palette
    static final int[] COLORS = {
            0,
            0xFF2E3440, // 远山黛
            0xFF2B3A4A, // 雾霭蓝
            0xFF24403B, // 松烟
            0xFF4A3B33, // 暖檀
            0xFF3B3350, // 暮山紫
            0xFFECE9E3, // 月白
            0xFFDCE8E4, // 青瓷
            0xFF3A3F46, // 岩灰
    };
    static final String[] COLOR_NAMES = {
            "跟随系统颜色", "远山黛", "雾霭蓝", "松烟", "暖檀", "暮山紫", "月白", "青瓷", "岩灰"
    };

    private ParallelManager() {
    }

    static boolean isTablet(Activity a) {
        try {
            int sw = a.getResources().getConfiguration().smallestScreenWidthDp;
            if (sw >= 600) return true;
            int minPx;
            float density;
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowMetrics wm = a.getWindowManager().getMaximumWindowMetrics();
                android.graphics.Rect b = wm.getBounds();
                minPx = Math.min(b.width(), b.height());
                density = a.getResources().getDisplayMetrics().density;
            } else {
                android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                minPx = Math.min(dm.widthPixels, dm.heightPixels);
                density = dm.density;
            }
            return density > 0 && (minPx / density) >= 600f;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void install(Activity activity) {
        try {
            if (activity == null || activity.isFinishing()) return;
            if (Build.VERSION.SDK_INT < 24) return;
            boolean tab = isTablet(activity);
            Log.i(TAG, "install call " + activity.getClass().getSimpleName() + " sw=" + activity.getResources().getConfiguration().smallestScreenWidthDp + " tab=" + tab);
            if (!tab) {
                // Manifest orientation restrictions are removed globally so that large-screen
                // devices do not letterbox the app; on phones restore the original portrait lock.
                try {
                    activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                } catch (Throwable ignore) {
                }
                return; // phones untouched
            }
            if (!isMainHost(activity)) return; // only the main page uses the custom shell
            ViewGroup content = (ViewGroup) activity.findViewById(android.R.id.content);
            if (content == null) return;
            for (int i = 0; i < content.getChildCount(); i++) {
                View ch = content.getChildAt(i);
                if (ch instanceof QqHdShell) {
                    ((QqHdShell) ch).onReattach();
                    return;
                }
            }
            if (content.getChildCount() > 0) {
                QqHdShell shell = new QqHdShell(activity);
                shell.attachTo(content);
                Log.i(TAG, "install ok " + activity.getClass().getSimpleName());
            } else {
                // MediaActivity populates content after super.onAttachedToWindow() returns; retry soon
                scheduleInstall(activity, 0);
            }
        } catch (Throwable t) {
            Log.w(TAG, "install fail", t);
        }
    }

    /**
     * The activity window stays full-screen landscape, but Kugou's own UI must be laid out as a
     * 466dp-wide portrait phone page in the left column. Its runtime adaptation otherwise sees a
     * 1219dp landscape config and collapses the home page container to width 0.
     */
    static void applyPhoneConfig(Activity a) {
        try {
            android.content.res.Resources res = a.getResources();
            if (res == null) return;
            android.content.res.Configuration cfg = new android.content.res.Configuration(res.getConfiguration());
            if (cfg.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
                    && cfg.screenWidthDp == 466 && cfg.smallestScreenWidthDp == 466) return;
            cfg.orientation = android.content.res.Configuration.ORIENTATION_PORTRAIT;
            cfg.screenWidthDp = 466;
            cfg.screenHeightDp = 714;
            cfg.smallestScreenWidthDp = 466;
            cfg.screenLayout = (cfg.screenLayout & ~android.content.res.Configuration.SCREENLAYOUT_SIZE_MASK)
                    | android.content.res.Configuration.SCREENLAYOUT_SIZE_LARGE;
            cfg.screenLayout = (cfg.screenLayout & ~android.content.res.Configuration.SCREENLAYOUT_LONG_MASK)
                    | android.content.res.Configuration.SCREENLAYOUT_LONG_YES;
            res.updateConfiguration(cfg, res.getDisplayMetrics());
            Log.i(TAG, "phone-config applied w=" + cfg.screenWidthDp + " h=" + cfg.screenHeightDp);
        } catch (Throwable t) {
            Log.w(TAG, "phone-config fail " + t);
        }
    }

    static boolean isMainHost(Activity a) {
        try {
            return a != null && "com.kugou.android.app.MediaActivity".equals(a.getClass().getName());
        } catch (Throwable t) {
            return false;
        }
    }

    static void scheduleInstall(final Activity a, final int attempt) {
        if (a == null || attempt > 120) return;
        try {
            if (a.isFinishing() || a.isDestroyed()) return;
        } catch (Throwable ignore) {
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (!isTablet(a) || !isMainHost(a)) return;
                    ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
                    if (content == null) { scheduleInstall(a, attempt + 1); return; }
                    for (int i = 0; i < content.getChildCount(); i++) {
                        if (content.getChildAt(i) instanceof QqHdShell) return; // already installed
                    }
                    if (content.getChildCount() > 0) {
                        QqHdShell shell = new QqHdShell(a);
                        shell.attachTo(content);
                        Log.i(TAG, "install ok(delayed" + attempt + ") " + a.getClass().getSimpleName());
                    } else {
                        scheduleInstall(a, attempt + 1);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "install retry fail", t);
                }
            }
        }, 120);
    }

    /**
     * External-jump firewall. Returns true when an outgoing startActivity target is NOT our own app
     * (browser, app market, WeChat/QQ SDK jump, other deeplink apps, system settings...).
     */
    public static boolean shouldBlock(Context ctx, android.content.Intent in) {
        // v15: normal external jumps stay allowed (QQ/WeChat auth, browser, markets...);
        // only Kugou's "pirate version" warning page redirect is blocked.
        if (in == null) return false;
        try {
            String d = in.getDataString();
            if (d != null) {
                String s = d.toLowerCase();
                if (s.contains("activity.kugou.com/voo/v-") || s.contains("activity.kugou.com/page/v-")) {
                    Log.i(TAG, "FIREWALL block warning jump " + d);
                    return true;
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    public static boolean shouldBlockDisabled(Context ctx, android.content.Intent in) {
        if (in == null) return false;
        try {
            String own = ctx.getPackageName();
            android.content.ComponentName cn = in.getComponent();
            if (cn != null) {
                String p = cn.getPackageName();
                if (p == null) return false;
                boolean block = !p.equals(own);
                if (block) Log.i(TAG, "FIREWALL block explicit " + p + " " + in);
                return block;
            }
            String pkg = in.getPackage();
            if (pkg != null) {
                boolean block = !pkg.equals(own);
                if (block) Log.i(TAG, "FIREWALL block pkg " + pkg + " " + in);
                return block;
            }
            // Implicit intent: allow only if it resolves to one of our own activities
            try {
                android.content.pm.ResolveInfo ri = ctx.getPackageManager().resolveActivity(in, 0);
                if (ri != null && ri.activityInfo != null) {
                    boolean block = !own.equals(ri.activityInfo.packageName);
                    if (block) Log.i(TAG, "FIREWALL block implicit -> " + ri.activityInfo.packageName + " " + in);
                    return block;
                }
            } catch (Throwable ignore) {
            }
            Log.i(TAG, "FIREWALL block unresolved " + in);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "FIREWALL err", t);
            return true;
        }
    }

    static int paneColor(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int idx = sp.getInt(KEY_COLOR, 0);
        if (idx > 0 && idx < COLORS.length) return COLORS[idx];
        return systemColor(ctx);
    }

    static int systemColor(Context ctx) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                int accent = ctx.getColor(android.R.color.system_accent1_500);
                return blend(accent, 0xFF15171C, 0.68f);
            } catch (Throwable ignore) {
            }
        }
        return 0xFF2E3440;
    }

    static int blend(int a, int b, float t) {
        float it = 1f - t;
        int r = (int) (Color.red(a) * it + Color.red(b) * t);
        int g = (int) (Color.green(a) * it + Color.green(b) * t);
        int bl = (int) (Color.blue(a) * it + Color.blue(b) * t);
        return Color.rgb(r, g, bl);
    }

    static boolean isLight(int color) {
        double lum = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0;
        return lum > 0.62;
    }

    // =====================================================================
    //  Host: container that wraps original content + right pane
    // =====================================================================
    static final class Host extends FrameLayout {
        static final int SINGLE = 0, PARALLEL = 1, COLLAPSED = 2, FULL = 3;

        final Activity act;
        final FrameLayout left;
        final Pane pane;
        final GlyphView handle;
        final Controller ctl;
        final Handler handler = new Handler(Looper.getMainLooper());
        FrameLayout.LayoutParams leftLp, paneLp, handleLp;

        int state = SINGLE;
        int landState = PARALLEL;
        int leftW;
        boolean animating;
        boolean wasMulti;
        boolean started;
        long lastTouch;
        ValueAnimator anim;
        ViewGroup contentParent;
        View appRoot;
        int lastLeftPx = -1;

        void attachTo(ViewGroup content) {
            contentParent = content;
            for (int i = 0; i < content.getChildCount(); i++) {
                View ch = content.getChildAt(i);
                if (!(ch instanceof Host)) {
                    appRoot = ch;
                    break;
                }
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            content.addView(this, lp);
            setBackgroundColor(0x00000000);
        }

        final Runnable ticker = new Runnable() {
            @Override
            public void run() {
                try {
                    tick();
                } catch (Throwable t) {
                    Log.w(TAG, "tick", t);
                }
                handler.postDelayed(this, 250);
            }
        };

        Host(Activity a) {
            super(a);
            act = a;
            setBackgroundColor(0x00000000);
            setClipChildren(true);
            left = new FrameLayout(a);
            left.setBackgroundColor(0xFFF7F8FA);
            pane = new Pane(a, this);
            addView(pane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            pane.setVisibility(GONE);
            handle = new GlyphView(a);
            handle.setGlyph(GlyphView.CHEVRON_LEFT);
            handle.setBackground(pill(a, 0xCCFFFFFF, 14));
            handle.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    setState(PARALLEL, true);
                }
            });
            handle.setVisibility(GONE);
            addView(handle, new FrameLayout.LayoutParams(dp(26), dp(88), Gravity.END | Gravity.CENTER_VERTICAL));
            pane.applyTheme();
            ctl = new Controller(a.getApplicationContext());
            // MediaActivity is declared portrait in the manifest; without this the tablet can never
            // rotate into landscape and the Host would never get a chance to switch into dual-pane.
            // In multi-window (split screen) stay portrait as required.
            requestOrient(isMulti() ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        }

        void onReattach() {
            if (getParent() == null) return;
            refreshMode(false);
        }

        void startTicker() {
            if (started) return;
            started = true;
            lastTouch = SystemClock.uptimeMillis();
            handler.postDelayed(ticker, 300);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            startTicker();
            post(new Runnable() {
                @Override
                public void run() {
                    refreshMode(false);
                }
            });
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            started = false;
            handler.removeCallbacks(ticker);
            if (anim != null) anim.cancel();
            try {
                if (act != null && !act.isFinishing() && !act.isDestroyed()) {
                    scheduleInstall(act, 40); // content may have been replaced (setContentView again)
                }
            } catch (Throwable ignore) {
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            int sw = fullW(), sh = fullH();
            int nw = Math.min(dp(466), sw * 55 / 100);
            if (nw != leftW) {
                leftW = nw;
                if (state == PARALLEL || state == FULL) setLeftWidth(state == FULL ? 0 : leftW);
            }
            refreshMode(false);
        }

        int fullW() {
            try {
                View p = (View) getParent();
                if (p != null && p.getWidth() > 0) return p.getWidth();
            } catch (Throwable ignore) {
            }
            return getWidth();
        }

        int fullH() {
            try {
                View p = (View) getParent();
                if (p != null && p.getHeight() > 0) return p.getHeight();
            } catch (Throwable ignore) {
            }
            return getHeight();
        }

        boolean isLandscape() {
            return fullW() > fullH() && fullW() > 0;
        }

        boolean isMulti() {
            try {
                return Build.VERSION.SDK_INT >= 24 && act != null && !act.isFinishing() && act.isInMultiWindowMode();
            } catch (Throwable t) {
                return false;
            }
        }

        void requestOrient(int o) {
            try {
                if (act != null && !act.isFinishing() && act.getRequestedOrientation() != o) {
                    act.setRequestedOrientation(o);
                }
            } catch (Throwable t) {
            }
        }

        void refreshMode(boolean animate) {
            if (fullW() <= 0 || act == null) return;
            if (!isMulti()) applyPhoneConfig(act);
            boolean multi = isMulti();
            if (!multi) Log.i(TAG, "refresh " + fullW() + "x" + fullH() + " state=" + state + " landState=" + landState);
            if (multi) {
                requestOrient(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                applyState(SINGLE, false);
                return;
            }
            requestOrient(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
            if (isLandscape()) {
                int target = landState;
                if (target == FULL && !ctl.isPlaying()) target = PARALLEL;
                applyState(target, animate);
            } else {
                applyState(SINGLE, false);
            }
        }

        void setState(int target, boolean animate) {
            if (isLandscape() && !isMulti()) landState = target;
            applyState(target, animate);
            if (target == FULL) setBars(true);
            else setBars(false);
        }

        void applyState(int target, boolean animate) {
            if (act == null) return;
            if (leftW <= 0 && fullW() > 0) leftW = Math.min(dp(466), fullW() * 55 / 100);
            boolean fromFull = state == FULL;
            state = target;
            lastTouch = SystemClock.uptimeMillis();
            int W = fullW();
            int cur = lastLeftPx >= 0 ? lastLeftPx : W;
            Log.i(TAG, "state=" + target + " from=" + fromFull + " W=" + W + " H=" + getHeight() + " leftW=" + leftW + " cur=" + cur + " anim=" + animate);
            if (target == SINGLE) {
                if (anim != null) anim.cancel();
                setLeftWidth(ViewGroup.LayoutParams.MATCH_PARENT);
                pane.setVisibility(GONE);
                handle.setVisibility(GONE);
                pane.hideControls(false);
                setBars(false);
            } else if (target == PARALLEL) {
                handle.setVisibility(GONE);
                pane.setVisibility(VISIBLE);
                pane.setMode(Pane.MODE_PARALLEL);
                if (!fromFull) pane.showControls(false);
                animateLeft(cur, leftW, animate);
            } else if (target == COLLAPSED) {
                pane.setMode(Pane.MODE_PARALLEL);
                animateLeft(cur, W, animate);
            } else if (target == FULL) {
                handle.setVisibility(GONE);
                pane.setVisibility(VISIBLE);
                pane.setMode(Pane.MODE_FULL);
                animateLeft(cur, 0, animate);
            }
        }

        void animateLeft(final int from, final int to, boolean animate) {
            if (anim != null) anim.cancel();
            if (!animate || !isLaidOut() || from == to || Math.abs(from - to) < 2) {
                setLeftWidth(to);
                afterLeftAnim();
                return;
            }
            animating = true;
            anim = ValueAnimator.ofInt(from, to);
            anim.setDuration(260);
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    setLeftWidth((Integer) a.getAnimatedValue());
                }
            });
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator a) {
                    animating = false;
                    afterLeftAnim();
                }
            });
            anim.start();
        }

        void afterLeftAnim() {
            if (state == COLLAPSED) {
                pane.setVisibility(GONE);
                handle.setVisibility(VISIBLE);
                setLeftWidth(fullW());
            }
            if (state == FULL) {
                pane.onEnterFull();
            }
        }

        void setLeftWidth(int px) {
            boolean match = px == ViewGroup.LayoutParams.MATCH_PARENT;
            int W = fullW();
            if (W <= 0) return;
            int leftPx = match ? W : Math.max(0, Math.min(px, W));
            if (state == SINGLE) {
                if (appRoot != null) {
                    try {
                        ViewGroup.LayoutParams alp = appRoot.getLayoutParams();
                        if (alp != null && alp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                            alp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                            appRoot.setLayoutParams(alp);
                        }
                    } catch (Throwable ignore) {
                    }
                }
                // stay VISIBLE with width 0 so that rotation changes still reach onSizeChanged
                if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
                setBackgroundColor(0x00000000);
                FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) getLayoutParams();
                if (slp != null) {
                    boolean sneed = false;
                    if (slp.width != 0) { slp.width = 0; sneed = true; }
                    if (slp.height != ViewGroup.LayoutParams.MATCH_PARENT) { slp.height = ViewGroup.LayoutParams.MATCH_PARENT; sneed = true; }
                    int sgrav = Gravity.END | Gravity.TOP;
                    if (slp.gravity != sgrav) { slp.gravity = sgrav; sneed = true; }
                    if (slp.leftMargin != 0 || slp.topMargin != 0) { slp.leftMargin = 0; slp.topMargin = 0; sneed = true; }
                    if (sneed) setLayoutParams(slp);
                }
                lastLeftPx = W;
                return;
            }
            if (appRoot != null) {
                try {
                    ViewGroup.LayoutParams alp = appRoot.getLayoutParams();
                    if (alp != null) {
                        int want = match ? ViewGroup.LayoutParams.MATCH_PARENT : leftPx;
                        if (alp.width != want) {
                            alp.width = want;
                            appRoot.setLayoutParams(alp);
                        }
                    }
                } catch (Throwable ignore) {
                }
            }
            int hostW;
            boolean opaque = true;
            if (state == COLLAPSED && !animating) {
                // collapsed: whole app page fills the screen, only the floating handle stays on top
                hostW = W;
                opaque = false;
            } else {
                hostW = Math.max(0, W - leftPx);
            }
            lastLeftPx = leftPx;
            if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
            setBackgroundColor(opaque ? 0xFF101114 : 0x00000000);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
            if (lp == null) return;
            boolean need = false;
            if (lp.width != hostW) { lp.width = hostW; need = true; }
            if (lp.height != ViewGroup.LayoutParams.MATCH_PARENT) { lp.height = ViewGroup.LayoutParams.MATCH_PARENT; need = true; }
            int grav = Gravity.END | Gravity.TOP;
            if (lp.gravity != grav) { lp.gravity = grav; need = true; }
            if (lp.leftMargin != 0 || lp.topMargin != 0) { lp.leftMargin = 0; lp.topMargin = 0; need = true; }
            if (need) setLayoutParams(lp);
        }

        void setBars(boolean hide) {
            if (Build.VERSION.SDK_INT < 30) return;
            try {
                if (act == null || act.getWindow() == null) return;
                WindowInsetsController wic = act.getWindow().getInsetsController();
                if (wic == null) return;
                if (hide) {
                    wic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    wic.hide(WindowInsets.Type.systemBars());
                } else {
                    wic.show(WindowInsets.Type.systemBars());
                }
            } catch (Throwable ignore) {
            }
        }

        void applyTheme() {
            pane.applyTheme();
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                lastTouch = SystemClock.uptimeMillis();
                if (state == FULL && pane.controlsHidden && ctl.hasTrack()) {
                    pane.showControls(true);
                    return true;
                }
            }
            return super.dispatchTouchEvent(ev);
        }

        void tick() {
            if (fullW() <= 0 || act == null || act.isFinishing()) return;
            boolean multi = isMulti();
            if (multi != wasMulti) {
                wasMulti = multi;
                refreshMode(false);
            }
            ctl.poll();
            boolean playing = ctl.isPlaying();
            pane.bind(ctl);
            long idle = SystemClock.uptimeMillis() - lastTouch;
            if (state == PARALLEL && playing && !animating && idle >= 10000) {
                setState(FULL, true);
                pane.hideControls(true);
            } else if (state == FULL) {
                if (!playing && !animating) {
                    setState(PARALLEL, true);
                    pane.showControls(false);
                } else if (!pane.controlsHidden && !animating && idle >= 10000) {
                    pane.hideControls(true);
                }
            }
        }

        int dp(float v) {
            return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
        }
    }

    static GradientDrawable pill(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radiusDp * c.getResources().getDisplayMetrics().density);
        return d;
    }

    // =====================================================================
    //  FluidBar: OPPO fluid-cloud style slim progress bar
    // =====================================================================
    static final class FluidBar extends View {
        interface Listener {
            void onProgressChanged(FluidBar b, int p, boolean fromUser);
            void onStartTrackingTouch(FluidBar b);
            void onStopTrackingTouch(FluidBar b);
        }

        int max = 1000, progress;
        int progressColor = 0xFFFFFFFF, trackColor = 0x40FFFFFF, thumbColor = 0xFFFFFFFF;
        boolean tracking;
        Listener listener;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;

        FluidBar(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setClickable(true);
        }

        void setMax(int m) {
            max = Math.max(1, m);
        }

        void setProgress(int p) {
            p = Math.max(0, Math.min(max, p));
            if (progress != p) {
                progress = p;
                invalidate();
            }
        }

        int getProgress() {
            return progress;
        }

        void setProgressTintList(ColorStateList c) {
            if (c != null) progressColor = c.getDefaultColor();
            invalidate();
        }

        void setThumbTintList(ColorStateList c) {
            if (c != null) thumbColor = c.getDefaultColor();
            invalidate();
        }

        void setProgressBackgroundTintList(ColorStateList c) {
            if (c != null) trackColor = c.getDefaultColor();
            invalidate();
        }

        void setOnSeekBarChangeListener(Listener l) {
            listener = l;
        }

        float left() {
            return 7 * d;
        }

        float right() {
            return getWidth() - 7 * d;
        }

        void fromTouch(float x) {
            float l = left(), r = right();
            int p = (int) Math.round((x - l) / Math.max(1, r - l) * max);
            p = Math.max(0, Math.min(max, p));
            if (p != progress) {
                progress = p;
                invalidate();
                if (listener != null) listener.onProgressChanged(this, p, true);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!isEnabled()) return false;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    tracking = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    if (listener != null) listener.onStartTrackingTouch(this);
                    fromTouch(ev.getX());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (tracking) fromTouch(ev.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (tracking) {
                        tracking = false;
                        if (ev.getActionMasked() == MotionEvent.ACTION_UP) fromTouch(ev.getX());
                        if (listener != null) listener.onStopTrackingTouch(this);
                        invalidate();
                    }
                    return true;
            }
            return super.onTouchEvent(ev);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), cy = getHeight() / 2f;
            float l = left(), r = right();
            float th = (tracking ? 5f : 3.6f) * d; // track thickness
            float rad = th / 2f;
            // track
            paint.setColor(trackColor);
            cv.drawRoundRect(l, cy - rad, r, cy + rad, rad, rad, paint);
            // progress
            float ratio = Math.max(0f, Math.min(1f, progress / (float) max));
            float px = l + (r - l) * ratio;
            if (px > l + 0.5f) {
                paint.setColor(progressColor);
                cv.drawRoundRect(l, cy - rad, px, cy + rad, rad, rad, paint);
            }
            // soft thumb dot (grows slightly while dragging)
            float tr = (tracking ? 6.2f : 4.6f) * d;
            paint.setColor(thumbColor);
            cv.drawCircle(px, cy, tr, paint);
            // subtle inner glow dot
            paint.setColor(0x55FFFFFF);
            cv.drawCircle(px - tr * 0.25f, cy - tr * 0.25f, tr * 0.35f, paint);
        }
    }

    // =====================================================================
    //  Controller: reads playback state from own notification / MediaSession
    // =====================================================================
    static final class Controller {
        final Context ctx;
        boolean playing;
        String title = "";
        String artist = "";
        Bitmap art;
        long duration;
        long position;
        long positionAt;
        float speed = 1f;

        MediaController mc;
        MediaSession.Token token;
        PendingIntent piPrev, piToggle, piNext;
        String lastKey = "";
        boolean trackChanged;

        Controller(Context c) {
            ctx = c;
        }

        boolean hasTrack() {
            return !TextUtils.isEmpty(title);
        }

        boolean isPlaying() {
            return playing && hasTrack();
        }

        long currentPosition() {
            if (duration <= 0) return 0;
            long p = position;
            if (playing) p += (long) ((SystemClock.elapsedRealtime() - positionAt) * speed);
            if (p < 0) p = 0;
            if (p > duration) p = duration;
            return p;
        }

        void toggle() {
            if (mc != null) {
                try {
                    PlaybackState ps = mc.getPlaybackState();
                    boolean nowPlaying = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
                    if (nowPlaying) mc.getTransportControls().pause();
                    else mc.getTransportControls().play();
                    return;
                } catch (Throwable ignore) {
                }
            }
            send(piToggle);
        }

        void next() {
            if (mc != null) {
                try {
                    mc.getTransportControls().skipToNext();
                    return;
                } catch (Throwable ignore) {
                }
            }
            send(piNext);
        }

        void prev() {
            if (mc != null) {
                try {
                    mc.getTransportControls().skipToPrevious();
                    return;
                } catch (Throwable ignore) {
                }
            }
            send(piPrev);
        }

        void seek(long ms) {
            if (mc == null) return;
            try {
                mc.getTransportControls().seekTo(ms);
                position = ms;
                positionAt = SystemClock.elapsedRealtime();
            } catch (Throwable ignore) {
            }
        }

        void send(PendingIntent pi) {
            if (pi == null) return;
            try {
                pi.send();
            } catch (Throwable t) {
                Log.w(TAG, "send action fail", t);
            }
        }

        void poll() {
            boolean got = false;
            String nt = null, na = null;
            Bitmap nb = null;
            boolean hasToken = false;
            PendingIntent pPrev = null, pToggle = null, pNext = null;
            try {
                if (Build.VERSION.SDK_INT >= 23) {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    StatusBarNotification[] arr = nm == null ? null : nm.getActiveNotifications();
                    if (arr != null) {
                        Notification best = null;
                        Bundle be = null;
                        int bestScore = -1;
                        for (StatusBarNotification sbn : arr) {
                            if (sbn == null || sbn.getNotification() == null) continue;
                            Notification n = sbn.getNotification();
                            Bundle e = n.extras;
                            if (e == null) continue;
                            int score = 0;
                            boolean hasSession;
                            try {
                                hasSession = e.getParcelable(Notification.EXTRA_MEDIA_SESSION) != null;
                            } catch (Throwable t) {
                                hasSession = false;
                            }
                            if (hasSession) score += 100;
                            CharSequence t0 = e.getCharSequence(Notification.EXTRA_TITLE);
                            if (t0 != null && t0.length() > 0) score += 10;
                            if (n.actions != null) score += Math.min(n.actions.length, 5) * 2;
                            if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) score += 5;
                            if (score > bestScore && score >= 12) {
                                bestScore = score;
                                best = n;
                                be = e;
                            }
                        }
                        if (best != null) {
                            got = true;
                            nt = str(be.getCharSequence(Notification.EXTRA_TITLE));
                            na = str(be.getCharSequence(Notification.EXTRA_TEXT));
                            if (TextUtils.isEmpty(na)) na = str(be.getCharSequence(Notification.EXTRA_SUB_TEXT));
                            try {
                                Parcelable pb = be.getParcelable(Notification.EXTRA_LARGE_ICON_BIG);
                                if (pb instanceof Bitmap) nb = (Bitmap) pb;
                                if (nb == null) {
                                    Parcelable p2 = be.getParcelable(Notification.EXTRA_LARGE_ICON);
                                    if (p2 instanceof Bitmap) nb = (Bitmap) p2;
                                }
                            } catch (Throwable ignore) {
                            }
                            try {
                                Object tk = be.getParcelable(Notification.EXTRA_MEDIA_SESSION);
                                if (tk instanceof MediaSession.Token) {
                                    token = (MediaSession.Token) tk;
                                    hasToken = true;
                                }
                            } catch (Throwable ignore) {
                            }
                            if (best.actions != null) {
                                for (int i = 0; i < best.actions.length; i++) {
                                    Notification.Action a = best.actions[i];
                                    if (a == null) continue;
                                    String at = a.title == null ? "" : a.title.toString().toLowerCase();
                                    if (at.contains("上一") || at.contains("prev") || at.contains("previous")) {
                                        if (pPrev == null) pPrev = a.actionIntent;
                                    } else if (at.contains("下一") || at.contains("next")) {
                                        if (pNext == null) pNext = a.actionIntent;
                                    } else if (at.contains("暂停") || at.contains("播放") || at.contains("pause") || at.contains("play") || at.contains("resume")) {
                                        if (pToggle == null) pToggle = a.actionIntent;
                                    }
                                }
                                if (best.actions.length >= 3) {
                                    if (pPrev == null) pPrev = best.actions[0].actionIntent;
                                    if (pToggle == null) pToggle = best.actions[1].actionIntent;
                                    if (pNext == null && best.actions.length >= 3) {
                                        for (Notification.Action a : best.actions) {
                                            if (a != null && a.actionIntent != pPrev && a.actionIntent != pToggle) {
                                                pNext = a.actionIntent;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "poll notif", t);
            }

            boolean np = false;
            boolean havePs = false;
            if (hasToken) {
                try {
                    if (mc == null || !token.equals(mc.getSessionToken())) {
                        mc = new MediaController(ctx, token);
                    }
                    MediaMetadata md = mc.getMetadata();
                    if (md != null) {
                        String t2 = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                        String a2 = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                        if (TextUtils.isEmpty(a2)) a2 = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                        if (!TextUtils.isEmpty(t2)) nt = t2;
                        if (!TextUtils.isEmpty(a2)) na = a2;
                        long d2 = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                        if (d2 > 0) duration = d2;
                        Bitmap b2 = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                        if (b2 == null) b2 = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                        if (b2 != null) nb = b2;
                    }
                    PlaybackState ps = mc.getPlaybackState();
                    if (ps != null) {
                        havePs = true;
                        int st = ps.getState();
                        np = st == PlaybackState.STATE_PLAYING;
                        long pp = ps.getPosition();
                        if (pp >= 0) {
                            position = pp;
                            positionAt = SystemClock.elapsedRealtime();
                        }
                        long d3 = ps.getBufferedPosition();
                        speed = ps.getPlaybackSpeed();
                        if (speed <= 0f) speed = 1f;
                        if (duration <= 0 && d3 > 0) { /* keep 0 */ }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "poll session", t);
                    mc = null;
                    token = null;
                    hasToken = false;
                }
            } else {
                mc = null;
            }

            if (got && nt != null) {
                if (!havePs) {
                    // fallback: system music-active flag
                    try {
                        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                        np = am != null && am.isMusicActive();
                    } catch (Throwable ignore) {
                    }
                    positionAt = SystemClock.elapsedRealtime();
                }
                piPrev = pPrev;
                piToggle = pToggle;
                piNext = pNext;
                if (!TextUtils.isEmpty(nt)) {
                    String newKey = nt + "|" + (na == null ? "" : na);
                    trackChanged = !newKey.equals(lastKey);
                    lastKey = newKey;
                } else {
                    trackChanged = false;
                }
                title = nt == null ? "" : nt;
                artist = na == null ? "" : na;
                art = nb;
                playing = np;
            } else {
                trackChanged = false;
                playing = false;
                title = "";
                artist = "";
                art = null;
                duration = 0;
                position = 0;
                lastKey = "";
            }
        }

        static String str(CharSequence cs) {
            return cs == null ? "" : cs.toString();
        }
    }

    // =====================================================================
    //  Glyph: vector icon view drawn with Canvas
    // =====================================================================
    static class GlyphView extends View {
        static final int PLAY = 0, PAUSE = 1, PREV = 2, NEXT = 3, CHEVRON_RIGHT = 4, CHEVRON_LEFT = 5, SPLIT = 6, GEAR = 7;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        int glyph = PLAY;
        int color = Color.WHITE;

        GlyphView(Context c) {
            super(c);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setClickable(true);
        }

        void setGlyph(int g) {
            if (glyph != g) {
                glyph = g;
                invalidate();
            }
        }

        void setGlyphColor(int c) {
            if (color != c) {
                color = c;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float cx = w / 2f, cy = h / 2f;
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeWidth(s * 0.09f);
            path.reset();
            switch (glyph) {
                case PLAY:
                    path.moveTo(cx - s * 0.17f, cy - s * 0.25f);
                    path.lineTo(cx + s * 0.27f, cy);
                    path.lineTo(cx - s * 0.17f, cy + s * 0.25f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case PAUSE:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(cx - s * 0.14f, cy - s * 0.23f, cx - s * 0.14f, cy + s * 0.23f, paint);
                    canvas.drawLine(cx + s * 0.14f, cy - s * 0.23f, cx + s * 0.14f, cy + s * 0.23f, paint);
                    break;
                case PREV:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(cx - s * 0.23f, cy - s * 0.2f, cx - s * 0.23f, cy + s * 0.2f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    path.moveTo(cx + s * 0.23f, cy - s * 0.22f);
                    path.lineTo(cx - s * 0.09f, cy);
                    path.lineTo(cx + s * 0.23f, cy + s * 0.22f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case NEXT:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(cx + s * 0.23f, cy - s * 0.2f, cx + s * 0.23f, cy + s * 0.2f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    path.moveTo(cx - s * 0.23f, cy - s * 0.22f);
                    path.lineTo(cx + s * 0.09f, cy);
                    path.lineTo(cx - s * 0.23f, cy + s * 0.22f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case CHEVRON_RIGHT:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(cx - s * 0.1f, cy - s * 0.2f, cx + s * 0.12f, cy, paint);
                    canvas.drawLine(cx + s * 0.12f, cy, cx - s * 0.1f, cy + s * 0.2f, paint);
                    break;
                case CHEVRON_LEFT:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(cx + s * 0.1f, cy - s * 0.2f, cx - s * 0.12f, cy, paint);
                    canvas.drawLine(cx - s * 0.12f, cy, cx + s * 0.1f, cy + s * 0.2f, paint);
                    break;
                case SPLIT:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawRoundRect(cx - s * 0.28f, cy - s * 0.2f, cx - s * 0.05f, cy + s * 0.2f, s * 0.04f, s * 0.04f, paint);
                    canvas.drawRoundRect(cx + s * 0.05f, cy - s * 0.2f, cx + s * 0.28f, cy + s * 0.2f, s * 0.04f, s * 0.04f, paint);
                    break;
                case GEAR:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawCircle(cx, cy, s * 0.13f, paint);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI / 4 * i;
                        float x1 = (float) (cx + Math.cos(a) * s * 0.22f);
                        float y1 = (float) (cy + Math.sin(a) * s * 0.22f);
                        float x2 = (float) (cx + Math.cos(a) * s * 0.31f);
                        float y2 = (float) (cy + Math.sin(a) * s * 0.31f);
                        canvas.drawLine(x1, y1, x2, y2, paint);
                    }
                    break;
            }
        }
    }

    // =====================================================================
    //  Pane: right side theme panel + self-drawn player
    // =====================================================================
    static final class Pane extends FrameLayout {
        static final int MODE_PARALLEL = 0, MODE_FULL = 1;

        final Activity act;
        final Host host;
        final LinearLayout content;
        final ImageView cover;
        final TextView title, artist, tCur, tDur, lyPrev, lyCur, lyNext;
        final LinearLayout lyricBox;
        final FluidBar seek;
        final GlyphView btnPrev, btnToggle, btnNext, btnCollapse, btnGear;

        int mode = MODE_PARALLEL;
        boolean controlsHidden;
        boolean dragging;
        boolean boundHasTrack;
        String boundTitle = "", boundArtist = "";
        String boundArtKey = "";
        Bitmap boundArt;
        Lyrics.Lrc lrc;
        String lyricKey = "";
        boolean lyricLoading;
        int lyricIndex = -2;
        long lyricAttemptAt;
        AlertDialog lyricDlg;
        LinearLayout lyricDlgList;
        ScrollView lyricDlgScroll;
        java.util.ArrayList<TextView> lyricDlgRows;
        int lyricDlgIdx = -2;

        Pane(Activity a, Host h) {
            super(a);
            act = a;
            host = h;
            setClickable(true);

            cover = new ImageView(a);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setClipToOutline(true);
            cover.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(new Rect(0, 0, view.getWidth(), view.getHeight()),
                            dp(view.getContext(), 20));
                }
            });

            title = new TextView(a);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setGravity(Gravity.CENTER);

            artist = new TextView(a);
            artist.setSingleLine(true);
            artist.setEllipsize(TextUtils.TruncateAt.END);
            artist.setGravity(Gravity.CENTER);

            lyPrev = new TextView(a);
            lyPrev.setGravity(Gravity.CENTER);
            lyPrev.setSingleLine(true);
            lyPrev.setEllipsize(TextUtils.TruncateAt.END);

            lyCur = new TextView(a);
            lyCur.setGravity(Gravity.CENTER);
            lyCur.setSingleLine(false);
            lyCur.setMaxLines(2);
            lyCur.setEllipsize(TextUtils.TruncateAt.END);
            lyCur.setIncludeFontPadding(false);
            lyCur.setLineSpacing(fp(4), 1.0f);
            lyCur.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);

            lyNext = new TextView(a);
            lyNext.setGravity(Gravity.CENTER);
            lyNext.setSingleLine(true);
            lyNext.setEllipsize(TextUtils.TruncateAt.END);

            lyricBox = new LinearLayout(a);
            lyricBox.setOrientation(LinearLayout.VERTICAL);
            lyricBox.setGravity(Gravity.CENTER_HORIZONTAL);
            lyricBox.addView(lyPrev, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lcLp.topMargin = fp(5);
            lcLp.bottomMargin = fp(5);
            lyricBox.addView(lyCur, lcLp);
            lyricBox.addView(lyNext, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            lyricBox.setPadding(fp(8), fp(8), fp(8), fp(8));
            lyricBox.setClickable(true);
            lyricBox.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    showFullLyrics();
                }
            });

            seek = new FluidBar(a);
            seek.setMax(1000);
            seek.setOnSeekBarChangeListener(new FluidBar.Listener() {
                @Override
                public void onProgressChanged(FluidBar sb, int p, boolean fromUser) {
                    if (fromUser && host.ctl.duration > 0) {
                        long ms = host.ctl.duration * p / 1000;
                        tCur.setText(fmt(ms));
                    }
                }

                @Override
                public void onStartTrackingTouch(FluidBar sb) {
                    dragging = true;
                }

                @Override
                public void onStopTrackingTouch(FluidBar sb) {
                    dragging = false;
                    if (host.ctl.duration > 0) host.ctl.seek(host.ctl.duration * sb.getProgress() / 1000);
                }
            });

            tCur = new TextView(a);
            tDur = new TextView(a);
            tCur.setText("00:00");
            tDur.setText("00:00");

            btnPrev = circleBtn(GlyphView.PREV, 46);
            btnToggle = circleBtn(GlyphView.PLAY, 64);
            btnNext = circleBtn(GlyphView.NEXT, 46);
            btnPrev.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.ctl.prev();
                }
            });
            btnToggle.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.ctl.toggle();
                }
            });
            btnNext.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.ctl.next();
                }
            });

            btnCollapse = new GlyphView(a);
            btnCollapse.setGlyph(GlyphView.CHEVRON_RIGHT);
            btnCollapse.setBackground(pill(a, 0x2EFFFFFF, 18));
            btnCollapse.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    Log.i(TAG, "collapse btn click state=" + host.state);
                    if (host.state == Host.FULL) {
                        host.setState(Host.PARALLEL, true);
                        showControls(false);
                    } else if (host.state == Host.PARALLEL) {
                        host.setState(Host.COLLAPSED, true);
                    }
                }
            });

            btnGear = new GlyphView(a);
            btnGear.setGlyph(GlyphView.GEAR);
            btnGear.setBackground(pill(a, 0x22FFFFFF, 16));
            btnGear.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    showColorDialog();
                }
            });

            // content column
            content = new LinearLayout(a);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(Gravity.CENTER_HORIZONTAL);

            LinearLayout times = new LinearLayout(a);
            times.setOrientation(LinearLayout.HORIZONTAL);
            times.setGravity(Gravity.CENTER_VERTICAL);
            times.addView(tCur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            times.addView(tDur, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            tDur.setGravity(Gravity.END);

            LinearLayout ctrl = new LinearLayout(a);
            ctrl.setOrientation(LinearLayout.HORIZONTAL);
            ctrl.setGravity(Gravity.CENTER);
            ctrl.addView(btnPrev, new LinearLayout.LayoutParams(fp(46), fp(46)));
            LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(fp(64), fp(64));
            midLp.leftMargin = fp(26);
            midLp.rightMargin = fp(26);
            ctrl.addView(btnToggle, midLp);
            ctrl.addView(btnNext, new LinearLayout.LayoutParams(fp(46), fp(46)));

            content.addView(cover, new LinearLayout.LayoutParams(fp(240), fp(240)));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = fp(22);
            tlp.leftMargin = fp(28);
            tlp.rightMargin = fp(28);
            content.addView(title, tlp);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = fp(6);
            alp.leftMargin = fp(28);
            alp.rightMargin = fp(28);
            content.addView(artist, alp);

            LinearLayout.LayoutParams lpl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpl.topMargin = fp(18);
            lpl.leftMargin = fp(28);
            lpl.rightMargin = fp(28);
            content.addView(lyricBox, lpl);

            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(fp(240), fp(26));
            slp.topMargin = fp(18);
            content.addView(seek, slp);
            LinearLayout.LayoutParams tmlp = new LinearLayout.LayoutParams(fp(240), ViewGroup.LayoutParams.WRAP_CONTENT);
            tmlp.topMargin = fp(2);
            content.addView(times, tmlp);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = fp(16);
            content.addView(ctrl, clp);

            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            addView(content, cl);

            FrameLayout.LayoutParams bcl = new FrameLayout.LayoutParams(fp(36), fp(36), Gravity.TOP | Gravity.START);
            bcl.topMargin = fp(18);
            bcl.leftMargin = fp(18);
            addView(btnCollapse, bcl);

            FrameLayout.LayoutParams bgl = new FrameLayout.LayoutParams(fp(32), fp(32), Gravity.TOP | Gravity.END);
            bgl.topMargin = fp(20);
            bgl.rightMargin = fp(20);
            addView(btnGear, bgl);

            applyTheme();
            setMode(MODE_PARALLEL);
        }

        int fp(float dp) {
            return dp(this.getContext(), dp);
        }

        GlyphView circleBtn(int glyph, float sizeDp) {
            GlyphView g = new GlyphView(act);
            g.setGlyph(glyph);
            g.setBackground(oval(act, 0x26FFFFFF));
            return g;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            applySizes();
        }

        void applyTheme() {
            int bg = paneColor(act);
            int top = blend(bg, 0xFFFFFFFF, isLight(bg) ? 0.10f : 0.07f);
            int bottom = blend(bg, 0xFF000000, 0.12f);
            GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bg, bottom});
            setBackground(d);
            int fg = isLight(bg) ? 0xFF1B1D21 : 0xFFFFFFFF;
            int fgDim = isLight(bg) ? 0x991B1D21 : 0x99FFFFFF;
            title.setTextColor(fg);
            artist.setTextColor(fgDim);
            tCur.setTextColor(fgDim);
            tDur.setTextColor(fgDim);
            lyCur.setTextColor(fg);
            lyPrev.setTextColor(fgDim);
            lyNext.setTextColor(fgDim);
            seek.setProgressTintList(ColorStateList.valueOf(fg));
            seek.setThumbTintList(ColorStateList.valueOf(fg));
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(isLight(bg) ? 0x331B1D21 : 0x40FFFFFF));
            btnToggle.setGlyphColor(fg);
            btnToggle.setBackground(oval(act, isLight(bg) ? 0x221B1D21 : 0x33FFFFFF));
            btnPrev.setGlyphColor(fg);
            btnPrev.setBackground(oval(act, isLight(bg) ? 0x141B1D21 : 0x1FFFFFFF));
            btnNext.setGlyphColor(fg);
            btnNext.setBackground(oval(act, isLight(bg) ? 0x141B1D21 : 0x1FFFFFFF));
            btnCollapse.setGlyphColor(fg);
            btnCollapse.setBackground(pill(act, isLight(bg) ? 0x1F1B1D21 : 0x2EFFFFFF, 18));
            btnGear.setGlyphColor(fgDim);
            btnGear.setBackground(oval(act, isLight(bg) ? 0x141B1D21 : 0x22FFFFFF));
            if (cover.getDrawable() == null) {
                GradientDrawable cd = new GradientDrawable();
                cd.setCornerRadius(fp(20));
                cd.setColor(isLight(bg) ? 0x221B1D21 : 0x26FFFFFF);
                cover.setImageDrawable(cd);
            }
            if (host != null && host.handle != null) {
                host.handle.setGlyphColor(fg);
                host.handle.setBackground(pill(act, isLight(bg) ? 0xE6F4F2EE : 0xCC2A2D33, 13));
            }
        }

        void setMode(int m) {
            mode = m;
            btnCollapse.setGlyph(m == MODE_FULL ? GlyphView.SPLIT : GlyphView.CHEVRON_RIGHT);
            applySizes();
        }

        void applySizes() {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            boolean full = mode == MODE_FULL;
            int coverSize;
            if (full) {
                coverSize = Math.min((int) (w * 0.46f), (int) (h * 0.50f));
            } else {
                coverSize = Math.min(w - fp(96), fp(236));
            }
            if (coverSize < fp(120)) coverSize = fp(120);
            ViewGroup.LayoutParams lp = cover.getLayoutParams();
            if (lp.width != coverSize) {
                lp.width = coverSize;
                lp.height = coverSize;
                cover.setLayoutParams(lp);
            }
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 25 : 17);
            artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 16 : 13);
            lyCur.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 24 : 15);
            lyPrev.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 17 : 12);
            lyNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 17 : 12);
            tCur.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 13 : 11);
            tDur.setTextSize(TypedValue.COMPLEX_UNIT_SP, full ? 13 : 11);
            int pw = Math.max(coverSize, fp(200));
            ViewGroup.LayoutParams slp = seek.getLayoutParams();
            if (slp.width != pw) {
                slp.width = pw;
                seek.setLayoutParams(slp);
                ViewGroup.LayoutParams tmlp = tCur.getParent() instanceof View ? ((View) tCur.getParent()).getLayoutParams() : null;
                if (tmlp != null) {
                    tmlp.width = pw;
                    ((View) tCur.getParent()).setLayoutParams(tmlp);
                }
            }
            int gap = full ? fp(34) : fp(26);
            ViewGroup.LayoutParams mlpRaw = btnToggle.getLayoutParams();
            if (mlpRaw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams mlp = (LinearLayout.LayoutParams) mlpRaw;
                if (mlp.leftMargin != gap || mlp.rightMargin != gap) {
                    mlp.leftMargin = gap;
                    mlp.rightMargin = gap;
                    btnToggle.setLayoutParams(mlp);
                }
            }
        }

        void showControls(boolean animate) {
            controlsHidden = false;
            setControlsAlphaTarget(1f, animate ? 1000 : 0);
        }

        void hideControls(boolean animate) {
            controlsHidden = true;
            setControlsAlphaTarget(0f, animate ? 360 : 0);
        }

        ArrayList<View> controlViews() {
            ArrayList<View> vs = new ArrayList<>();
            vs.add(btnCollapse);
            vs.add(btnGear);
            vs.add(seek);
            vs.add((View) tCur.getParent());
            vs.add((View) btnPrev.getParent());
            return vs;
        }

        void setControlsAlphaTarget(float target, int dur) {
            final ArrayList<View> vs = controlViews();
            for (View v : vs) v.animate().cancel();
            if (dur <= 0) {
                for (View v : vs) v.setAlpha(target);
                return;
            }
            for (View v : vs) {
                v.animate().alpha(target).setDuration(dur).setInterpolator(new DecelerateInterpolator(1.2f)).start();
            }
        }

        void onEnterFull() {
            controlsHidden = true;
            for (View v : controlViews()) v.setAlpha(0f);
        }

        void bind(Controller c) {
            boolean has = c.hasTrack();
            if (has != boundHasTrack) {
                boundHasTrack = has;
                content.setVisibility(has ? VISIBLE : GONE);
            }
            if (!has) return;
            String t = c.title == null ? "" : c.title;
            String ar = c.artist == null ? "" : c.artist;
            boolean trackChanged = !t.equals(boundTitle) || !ar.equals(boundArtist);
            boundTitle = t;
            boundArtist = ar;
            title.setText(t);
            artist.setText(ar);
            updateLyric(c, t, ar, trackChanged);
            if (c.art != boundArt) {
                boundArt = c.art;
                if (c.art != null) {
                    cover.setImageBitmap(c.art);
                } else {
                    GradientDrawable cd = new GradientDrawable();
                    cd.setCornerRadius(fp(20));
                    cd.setColor(0x26FFFFFF);
                    cover.setImageDrawable(cd);
                }
            }
            btnToggle.setGlyph(c.playing ? GlyphView.PAUSE : GlyphView.PLAY);
            long dur = c.duration;
            if (dur > 0) {
                seek.setEnabled(true);
                seek.setAlpha(1f);
                if (!dragging) {
                    long pos = c.currentPosition();
                    seek.setProgress((int) (pos * 1000 / dur));
                    tCur.setText(fmt(pos));
                }
                tDur.setText(fmt(dur));
            } else {
                seek.setEnabled(false);
                seek.setAlpha(0.45f);
                tDur.setText("--:--");
                if (!dragging) {
                    seek.setProgress(0);
                    tCur.setText("00:00");
                }
            }
            if (trackChanged && (host.state == Host.PARALLEL || host.state == Host.FULL)) {
                playNewSongAnim();
            }
        }

        void updateLyric(Controller c, String t, String ar, boolean trackChanged) {
            String key = t + "\n" + ar;
            if (trackChanged || !key.equals(lyricKey)) {
                lyricKey = key;
                lrc = null;
                lyricIndex = -2;
                lyricLoading = true;
                if (lyricDlg != null && lyricDlg.isShowing()) {
                    try { lyricDlg.dismiss(); } catch (Throwable ignore) {}
                }
                lyricDlg = null;
                lyricDlgRows = null;
                lyPrev.setText("");
                lyNext.setText("");
                lyCur.setText("歌词加载中…");
                lyCur.setAlpha(0.55f);
                requestLyric(key, t, ar, c.duration);
                return;
            }
            if (lyricLoading) return;
            if (lrc == null || lrc.n == 0) {
                if (SystemClock.uptimeMillis() - lyricAttemptAt > 6000) {
                    lyricLoading = true;
                    lyPrev.setText("");
                    lyNext.setText("");
                    lyCur.setText("歌词加载中…");
                    lyCur.setAlpha(0.55f);
                    requestLyric(key, t, ar, c.duration);
                    return;
                }
                if (lyricIndex != -1) {
                    lyricIndex = -1;
                    lyPrev.setText("");
                    lyNext.setText("");
                    lyCur.setText("暂无歌词");
                    lyCur.setAlpha(0.55f);
                }
                return;
            }
            long pos = c.currentPosition() + Lyrics.OFFSET_MS;
            int idx = lrc.indexAt(pos);
            if (idx == lyricIndex) return;
            boolean nextLine = (idx == lyricIndex + 1);
            lyricIndex = idx;
            lyCur.setAlpha(1f);
            lyPrev.setText(idx > 0 ? lrc.lines[idx - 1] : "");
            lyCur.setText(idx >= 0 ? lrc.lines[idx] : "♪");
            lyNext.setText(idx + 1 < lrc.n ? lrc.lines[idx + 1] : "");
            updateLyricDialog(idx, false);
            if (nextLine) {
                lyCur.setTranslationY(fp(8));
                lyCur.animate().translationY(0f).setDuration(220).setInterpolator(new DecelerateInterpolator(1.6f)).start();
            }
        }

        void requestLyric(final String fk, String t, String ar, long dur) {
            lyricAttemptAt = SystemClock.uptimeMillis();
            Lyrics.fetch(act, t, ar, dur, new Lyrics.Cb() {
                @Override
                public void onResult(Lyrics.Lrc r) {
                    if (!fk.equals(lyricKey)) return;
                    lrc = r;
                    lyricIndex = -2;
                    lyricLoading = false;
                    if (r == null || r.n == 0) {
                        if (lyricDlg != null && lyricDlg.isShowing()) {
                            try { lyricDlg.dismiss(); } catch (Throwable ignore) {}
                        }
                    } else {
                        updateLyricDialog(lyricIndex, true);
                    }
                }
            });
        }

        void showFullLyrics() {
            if (act == null || act.isFinishing()) return;
            if (lrc == null || lrc.n == 0) return;
            if (lyricDlg != null && lyricDlg.isShowing()) return;
            try {
                int bg = paneColor(act);
                boolean light = isLight(bg);
                int fg = light ? 0xFF1B1D21 : 0xFFFFFFFF;
                int fgDim = light ? 0x661B1D21 : 0x66FFFFFF;
                FrameLayout root = new FrameLayout(act);
                GradientDrawable bgd = new GradientDrawable();
                bgd.setColor(bg);
                bgd.setCornerRadius(fp(28));
                root.setBackground(bgd);
                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(fp(26), fp(22), fp(26), fp(18));
                TextView hd = new TextView(act);
                hd.setText("全部歌词");
                hd.setTextSize(18);
                hd.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                hd.setTextColor(fg);
                hd.setGravity(Gravity.CENTER);
                col.addView(hd, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView sub = new TextView(act);
                sub.setText(title.getText() + " · " + artist.getText());
                sub.setTextSize(13);
                sub.setTextColor(fgDim);
                sub.setGravity(Gravity.CENTER);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subLp.topMargin = fp(4);
                col.addView(sub, subLp);
                ScrollView sv = new ScrollView(act);
                sv.setVerticalScrollBarEnabled(false);
                sv.setClipToPadding(false);
                LinearLayout list = new LinearLayout(act);
                list.setOrientation(LinearLayout.VERTICAL);
                list.setGravity(Gravity.CENTER_HORIZONTAL);
                list.setPadding(0, fp(26), 0, fp(26));
                java.util.ArrayList<TextView> rows = new java.util.ArrayList<>();
                for (int i = 0; i < lrc.n; i++) {
                    TextView tv = new TextView(act);
                    tv.setText(lrc.lines[i]);
                    tv.setGravity(Gravity.CENTER);
                    tv.setTextSize(17);
                    tv.setTextColor(fgDim);
                    tv.setPadding(fp(8), fp(10), fp(8), fp(10));
                    tv.setLineSpacing(0, 1.15f);
                    list.addView(tv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    rows.add(tv);
                }
                sv.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                svlp.topMargin = fp(10);
                col.addView(sv, svlp);
                TextView close = new TextView(act);
                close.setText("收起歌词");
                close.setGravity(Gravity.CENTER);
                close.setTextSize(15);
                close.setTextColor(fg);
                close.setPadding(fp(22), fp(10), fp(22), fp(10));
                close.setBackground(pill(act, light ? 0x1F1B1D21 : 0x2EFFFFFF, 22));
                close.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (lyricDlg != null) lyricDlg.dismiss();
                    }
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.topMargin = fp(10);
                clp.gravity = Gravity.CENTER_HORIZONTAL;
                col.addView(close, clp);
                root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                lyricDlgRows = rows;
                lyricDlgList = list;
                lyricDlgScroll = sv;
                lyricDlgIdx = -2;
                AlertDialog d = new AlertDialog.Builder(act).setView(root).create();
                d.setCanceledOnTouchOutside(true);
                lyricDlg = d;
                d.show();
                Window win = d.getWindow();
                if (win != null) {
                    win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                    DisplayMetrics dm = act.getResources().getDisplayMetrics();
                    int dw = Math.min(1500, (int) (dm.widthPixels * 0.72f));
                    int dh = Math.min(1400, (int) (dm.heightPixels * 0.82f));
                    win.setLayout(dw, dh);
                }
                updateLyricDialog(lyricIndex, true);
            } catch (Throwable t) {
                Log.w(TAG, "lyric dialog", t);
            }
        }

        void updateLyricDialog(int idx, boolean force) {
            if (lyricDlg == null || !lyricDlg.isShowing() || lyricDlgRows == null) return;
            if (!force && idx == lyricDlgIdx) return;
            lyricDlgIdx = idx;
            int bg = paneColor(act);
            boolean light = isLight(bg);
            int fg = light ? 0xFF1B1D21 : 0xFFFFFFFF;
            int fgDim = light ? 0x661B1D21 : 0x66FFFFFF;
            for (int i = 0; i < lyricDlgRows.size(); i++) {
                TextView tv = lyricDlgRows.get(i);
                boolean cur = i == idx;
                tv.setTextColor(cur ? fg : fgDim);
                tv.setTypeface(cur ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
                tv.setAlpha(cur ? 1f : 0.8f);
            }
            if (idx >= 0 && idx < lyricDlgRows.size()) {
                final ScrollView sv = lyricDlgScroll;
                final View row = lyricDlgRows.get(idx);
                sv.post(new Runnable() {
                    @Override
                    public void run() {
                        sv.smoothScrollTo(0, Math.max(0, row.getTop() - sv.getHeight() / 2 + row.getHeight() / 2));
                    }
                });
            }
        }

        void playNewSongAnim() {
            content.animate().cancel();
            content.setAlpha(0f);
            content.setTranslationY(fp(46));
            cover.setScaleX(0.92f);
            cover.setScaleY(0.92f);
            content.animate().alpha(1f).translationY(0f).setDuration(380).setInterpolator(new DecelerateInterpolator(1.6f)).start();
            cover.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new DecelerateInterpolator(1.4f)).start();
        }

        void showColorDialog() {
            if (act == null || act.isFinishing()) return;
            try {
                SharedPreferences sp = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                int cur = sp.getInt(KEY_COLOR, 0);
                new AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("右侧面板颜色")
                        .setSingleChoiceItems(COLOR_NAMES, cur, new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                act.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_COLOR, which).apply();
                                host.applyTheme();
                                d.dismiss();
                            }
                        })
                        .setNegativeButton("关闭", null)
                        .show();
            } catch (Throwable t) {
                Log.w(TAG, "color dialog", t);
            }
        }

        static String fmt(long ms) {
            if (ms < 0) ms = 0;
            long s = ms / 1000;
            return String.format("%02d:%02d", s / 60, s % 60);
        }
    }

    // =====================================================================
    //  Lyrics: Kugou LRC search/download + timed line index
    // =====================================================================
    static final class Lyrics {
        static final long OFFSET_MS = 150; // small latency compensation (notification poll + rendering)
        static final java.util.HashMap<String, Lrc> MEM = new java.util.HashMap<String, Lrc>();
        static final java.util.HashSet<String> EMPTY = new java.util.HashSet<String>();
        static final Handler UI = new Handler(Looper.getMainLooper());

        interface Cb {
            void onResult(Lrc r);
        }

        static final class Lrc {
            final long[] times;
            final String[] lines;
            final int n;

            Lrc(long[] t, String[] l, int n) {
                times = t;
                lines = l;
                this.n = n;
            }

            int indexAt(long pos) {
                int lo = 0, hi = n - 1, ans = -1;
                while (lo <= hi) {
                    int mid = (lo + hi) >>> 1;
                    if (times[mid] <= pos) {
                        ans = mid;
                        lo = mid + 1;
                    } else {
                        hi = mid - 1;
                    }
                }
                return ans;
            }
        }

        private Lyrics() {
        }

        static void fetch(final Context ctx, final String title, final String artist, final long duration, final Cb cb) {
            fetch(ctx, title, artist, duration, "", cb);
        }

        static void fetch(final Context ctx, final String title, final String artist, final long duration, final String hash, final Cb cb) {
            final String key = title + "\n" + artist;
            synchronized (MEM) {
                if (MEM.containsKey(key)) {
                    final Lrc r = MEM.get(key);
                    UI.post(new Runnable() {
                        public void run() {
                            cb.onResult(r);
                        }
                    });
                    return;
                }
                }
            final String fhash = hash == null ? "" : hash.trim().toLowerCase();
            new Thread(new Runnable() {
                public void run() {
                    Lrc r = null;
                    try {
                        r = load(title, artist, duration, fhash);
                    } catch (Throwable t) {
                        Log.w(TAG, "lyric load fail " + t);
                    }
                    synchronized (MEM) {
                        if (r != null && r.n > 0) MEM.put(key, r);
                    }
                    final Lrc fr = r;
                    UI.post(new Runnable() {
                        public void run() {
                            cb.onResult(fr);
                        }
                    });
                }
            }, "kg-lyric").start();
        }

        static String httpGet(String url) {
            java.net.HttpURLConnection c = null;
            try {
                c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setConnectTimeout(7000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
                c.setRequestProperty("Accept", "*/*");
                if (c.getResponseCode() != 200) return null;
                java.io.InputStream in = c.getInputStream();
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n, total = 0;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    total += n;
                    if (total > 1024 * 1024) break;
                }
                in.close();
                return new String(bo.toByteArray(), "UTF-8");
            } catch (Throwable t) {
                return null;
            } finally {
                if (c != null) {
                    try {
                        c.disconnect();
                    } catch (Throwable ignore) {
                    }
                }
            }
        }

        static org.json.JSONObject search(String kw, long durationSec) {
            try {
                String u = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=" + android.net.Uri.encode(kw);
                if (durationSec > 0) u += "&duration=" + durationSec;
                String s = httpGet(u);
                return s == null ? null : new org.json.JSONObject(s);
            } catch (Throwable t) {
                return null;
            }
        }

        static org.json.JSONObject searchHash(String hash, long durationSec) {
            try {
                String u = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&hash=" + android.net.Uri.encode(hash.toLowerCase());
                if (durationSec > 0) u += "&duration=" + durationSec;
                String s = httpGet(u);
                return s == null ? null : new org.json.JSONObject(s);
            } catch (Throwable t) {
                return null;
            }
        }

        static org.json.JSONObject pickCandidate(org.json.JSONArray cs, String title, long duration) {
            org.json.JSONObject best = null;
            double bestScore = 1e18;
            for (int i = 0; i < cs.length(); i++) {
                org.json.JSONObject o = cs.optJSONObject(i);
                if (o == null) continue;
                String song = o.optString("song", "");
                long d = o.optLong("duration", 0);
                if (d > 10000) d = d / 1000;
                double score = Math.abs(d - duration / 1000.0) * 1000.0;
                if (song.length() > 0 && !song.contains(title) && !title.contains(song)) score += 60000;
                if (score < bestScore) {
                    bestScore = score;
                    best = o;
                }
            }
            return best != null ? best : (cs.length() > 0 ? cs.optJSONObject(0) : null);
        }

        static Lrc tryDownload(org.json.JSONArray cs, String title, long duration, int maxTry) {
            if (cs == null || cs.length() == 0) return null;
            java.util.ArrayList<String> triedIds = new java.util.ArrayList<String>();
            int limit = Math.min(maxTry, cs.length());
            for (int pick = 0; pick < limit; pick++) {
                org.json.JSONObject best = null;
                double bestScore = 1e18;
                for (int i = 0; i < cs.length(); i++) {
                    org.json.JSONObject o = cs.optJSONObject(i);
                    if (o == null) continue;
                    String oid = o.optString("id", "");
                    if (triedIds.contains(oid)) continue;
                    String song = o.optString("song", "");
                    long d = o.optLong("duration", 0);
                    if (d > 10000) d = d / 1000;
                    double score = Math.abs(d - duration / 1000.0) * 1000.0;
                    if (song.length() > 0 && !song.contains(title) && !title.contains(song)) score += 60000;
                    if (score < bestScore) {
                        bestScore = score;
                        best = o;
                    }
                }
                if (best == null) break;
                String id = best.optString("id", "");
                String ak = best.optString("accesskey", "");
                triedIds.add(id);
                if (id.length() == 0 || ak.length() == 0) continue;
                String u2 = "https://lyrics.kugou.com/download?ver=1&client=pc&id=" + id + "&accesskey=" + ak + "&fmt=lrc&charset=utf8";
                String s2 = httpGet(u2);
                if (s2 == null) continue;
                try {
                    org.json.JSONObject d = new org.json.JSONObject(s2);
                    String content = d.optString("content", "");
                    if (content.length() == 0) continue;
                    byte[] raw = android.util.Base64.decode(content, android.util.Base64.DEFAULT);
                    String txt = new String(raw, "UTF-8");
                    Lrc r = parse(txt);
                    if (r != null && r.n > 0) return r;
                } catch (Throwable ignore) {
                }
            }
            return null;
        }

        static Lrc load(String title, String artist, long duration, String hash) throws Exception {
            long durSec = duration > 10000 ? duration / 1000 : duration;
            // 1) Kugou's own krc id is the most accurate: search by audio hash first.
            if (hash != null && hash.length() > 0) {
                org.json.JSONArray byHash = candidates(searchHash(hash, durSec));
                Lrc r = tryDownload(byHash, title, duration, 5);
                if (r != null) return r;
            }
            // 2) Keyword fallback. duration must be seconds; sending ms used to break matching.
            String k1 = title + " " + artist;
            org.json.JSONArray c1 = candidates(search(k1, durSec));
            Lrc r = tryDownload(c1, title, duration, 4);
            if (r != null) return r;
            org.json.JSONArray c2 = candidates(search(title, durSec));
            r = tryDownload(c2, title, duration, 4);
            if (r != null) return r;
            if (durSec > 0) {
                org.json.JSONArray c3 = candidates(search(k1, 0));
                r = tryDownload(c3, title, duration, 3);
                if (r != null) return r;
            }
            return null;
        }

        static org.json.JSONArray candidates(org.json.JSONObject j) {
            if (j == null) return null;
            org.json.JSONArray a = j.optJSONArray("candidates");
            return (a != null && a.length() > 0) ? a : null;
        }

        static Lrc parse(String text) {
            if (text == null) return null;
            String[] raw = text.replace("\r", "").split("\n");
            java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
            java.util.TreeMap<Long, String> map = new java.util.TreeMap<Long, String>();
            for (int i = 0; i < raw.length; i++) {
                String line = raw[i];
                if (line == null) continue;
                java.util.regex.Matcher m = p.matcher(line);
                ArrayList<Long> ts = new ArrayList<Long>();
                int end = 0;
                while (m.find()) {
                    try {
                        int mm = Integer.parseInt(m.group(1));
                        int ss = Integer.parseInt(m.group(2));
                        String frac = m.group(3);
                        int ms = 0;
                        if (frac != null) {
                            if (frac.length() == 1) ms = Integer.parseInt(frac) * 100;
                            else if (frac.length() == 2) ms = Integer.parseInt(frac) * 10;
                            else ms = Integer.parseInt(frac);
                        }
                        ts.add((long) (mm * 60 + ss) * 1000L + ms);
                        end = m.end();
                    } catch (Throwable ignore) {
                    }
                }
                if (ts.isEmpty()) continue;
                String txt = line.substring(end).trim();
                if (txt.length() == 0) continue;
                for (int k = 0; k < ts.size(); k++) map.put(ts.get(k), txt);
            }
            int n = map.size();
            if (n == 0) return null;
            long[] times = new long[n];
            String[] lines = new String[n];
            int i = 0;
            for (java.util.Map.Entry<Long, String> e : map.entrySet()) {
                times[i] = e.getKey();
                lines[i] = e.getValue();
                i++;
            }
            return new Lrc(times, lines, n);
        }
    }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable oval(Context c, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }
}