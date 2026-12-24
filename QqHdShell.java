package com.kugou.parallel;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.GestureDetector;
import android.view.animation.DecelerateInterpolator;
import android.view.Window;
import android.view.WindowManager;
import android.provider.Settings;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * QQ Music HD style shell drawn on top of the Kugou Concept engine.
 * Kugou provides the search/rank/play-url/lyrics endpoints; the whole UI is self drawn.
 */
public final class QqHdShell extends FrameLayout {
    static final String TAG = "KgQqHd";

    static int BG = 0xFF0E0F12;
    static int BG2 = 0xFF15171C;
    static int CARD = 0xFF1A1D24;
    static int CARD2 = 0xFF232732;
    static final int TEXT = 0xFFF3F5F7;
    static final int SUB = 0xFF9BA2AE;
    static final int DIM = 0xFF6F7682;
    static int GREEN = 0xFF31C27C;
    static int GREEN_DARK = 0xFF17945A;

    static final String K_THEME = "theme";
    static final String[][] THEMES = {
            {"system", "\u8ddf\u968f\u7cfb\u7edf"},
            {"green", "\u539f\u91ce\u7eff"},
            {"blue", "\u6d77\u6d0b\u84dd"},
            {"violet", "\u66ae\u5149\u7d2b"},
            {"sunset", "\u843d\u65e5\u6a59"},
            {"rose", "\u6a31\u7c89"},
            {"gold", "\u7425\u73c0\u91d1"}
    };

    static String readTheme(Context c) {
        try {
            String t = c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getString(K_THEME, "green");
            for (int i = 0; i < THEMES.length; i++) if (THEMES[i][0].equals(t)) return t;
        } catch (Throwable ignore) { }
        return "green";
    }

    static void saveTheme(Context c, String t) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putString(K_THEME, t).apply();
        } catch (Throwable ignore) { }
    }

    static int themeColor(Context c, String key) {
        if ("blue".equals(key)) return 0xFF3B9BFF;
        if ("violet".equals(key)) return 0xFF9B7BFF;
        if ("sunset".equals(key)) return 0xFFFF7A59;
        if ("rose".equals(key)) return 0xFFFF6B9A;
        if ("gold".equals(key)) return 0xFFE5B45A;
        if ("system".equals(key)) {
            try {
                if (Build.VERSION.SDK_INT >= 23) {
                    int id = c.getResources().getIdentifier("system_accent1_500", "color", "android");
                    if (id > 0) return c.getColor(id);
                }
            } catch (Throwable ignore) { }
            return 0xFF31C27C;
        }
        return 0xFF31C27C;
    }

    static String themeName(String key) {
        for (int i = 0; i < THEMES.length; i++) if (THEMES[i][0].equals(key)) return THEMES[i][1];
        return "\u539f\u91ce\u7eff";
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    static void initThemeStatic(Context c) {
        int accent = themeColor(c, readTheme(c));
        GREEN = accent;
        GREEN_DARK = ParallelManager.blend(accent, 0xFF000000, 0.36f);
        // Tinted dark base so the whole canvas follows the selected theme.
        BG = ParallelManager.blend(0xFF0A0B0E, accent, 0.10f);
        BG2 = ParallelManager.blend(0xFF12141A, accent, 0.14f);
        CARD = ParallelManager.blend(0xFF15171D, accent, 0.16f);
        CARD2 = ParallelManager.blend(0xFF1D2028, accent, 0.20f);
    }

    final Activity act;
    final Handler ui = new Handler(Looper.getMainLooper());
    final float d;
    int padTop, padBottom;
    boolean landscape;
    boolean playerOpen;
    boolean attached;
    boolean ticking;
    int curTab;

    // root chrome
    FrameLayout sideBox, bottomBox;
    View navIndicator, bottomIndicator;
    int navAnimIdx = -1, bottomAnimIdx = -1;
    LinearLayout sidebar;
    FrameLayout mainWrap;
    FrameLayout contentHost;
    LinearLayout bottomNav;
    FrameLayout miniWrap;
    LinearLayout miniBar;
    CoverView miniCover;
    TextView miniTitle, miniArtist, miniQueueBtn;
    IconView miniPlay;
    ParallelManager.FluidBar miniProgress;

    // pages
    FrameLayout homePage, searchPage, minePage;
    LinearLayout homeList, categoryRow, searchResults, mineList;
    TextView homeStatus, searchStatus, mineStatus;
    TextView meName, meDesc, meLoginLabel;
    LinearLayout meLoginBtn;
    EditText searchEdit;
    ScrollView searchScroll, mineScroll, homeScroll;

    // nav items
    final ArrayList<LinearLayout> navWindows = new ArrayList<LinearLayout>();
    final ArrayList<IconView> navIcons = new ArrayList<IconView>();
    final ArrayList<TextView> navLabels = new ArrayList<TextView>();
    final ArrayList<LinearLayout> bottomWindows = new ArrayList<LinearLayout>();
    final ArrayList<IconView> bottomIcons = new ArrayList<IconView>();
    final ArrayList<TextView> bottomLabels = new ArrayList<TextView>();

    // player
    FrameLayout playerOverlay;
    CoverView fullCover;
    TextView fullTitle, fullArtist, fullAlbum, fullCur, fullDur, fullLyricStatus;
    ParallelManager.FluidBar fullBar;
    IconView fullPlay;
    TextView fullModeBtn, fullHeart, fullAddBtn, fullTogetherBtn, fullQueueBtn;
    ScrollView lyricScroll;
    LinearLayout lyricList;
    final ArrayList<TextView> lyricRows = new ArrayList<TextView>();
    FrameLayout lyricWrap;
    DashLineView lyricDash;
    TextView lyricCursorTime;
    TextView lyricSeekChip;
    DanmakuView danmakuView;
    TextView fullDanmakuBtn;
    final ArrayList<String> danmakuTexts = new ArrayList<String>();
    String danmakuHash = "";
    int danmakuColor = 0xFFFFFFFF;
    TextView stLyricToggle, stLyricLock, stLyricUnlock;
    boolean lyricDragging, lyricFree, lyricReturning, lyricMoved;
    int lyricSelIdx = -1;
    ValueAnimator lyricAnim;
    Runnable lyricReturnTask;
    GestureDetector lyricGesture;
    ParallelManager.Lyrics.Lrc lrc;
    String lyricKey = "";
    int lyricIdx = -2;
    boolean lyricLoading;
    String fullOrientation = "";

    // data + engine
    final ArrayList<Song> homeSongs = new ArrayList<Song>();
    final ArrayList<Song> searchSongs = new ArrayList<Song>();
    final ArrayList<Song> recentSongs = new ArrayList<Song>();
    final ArrayList<Song> queue = new ArrayList<Song>();
    int queueIndex = -1;
    Song current;
    MediaPlayer mp;
    boolean preparing, playing;
    long durationMs, positionMs, positionAt;
    boolean barTracking;
    boolean loadedHome;
    AudioManager.OnAudioFocusChangeListener focusListener;
    boolean notifAsked;
    boolean vipFetching;
    TextView qualHint, fullQualityChip;
    LinearLayout qual128Btn, qual320Btn, qualFlacBtn, qualHiresBtn;
    TextView qual128T, qual320T, qualFlacT, qualHiresT;
    String vipUiUid = "";
    String vipUiDesc = "";
    LinearLayout themeRow;
    FrameLayout playlistPage;
    LinearLayout playlistList, playlistRows;
    TextView playlistTitle, playlistSub, playlistStatus, playlistMineStatus;
    ScrollView playlistScroll;
    boolean playlistsLoading, playlistsLoaded;
    String playlistsUid = "";
    Playlist currentPlaylist;
    final ArrayList<Playlist> playlists = new ArrayList<Playlist>();
    final HashSet<String> likedHashes = new HashSet<String>();
    final HashMap<String, Long> likedFileIds = new HashMap<String, Long>();
    final ArrayList<TextView> heartViews = new ArrayList<TextView>();
    boolean likedLoaded, likedLoading;
    String likedUid = "";
    String togetherGid = "", togetherLink = "";
    Runnable togetherHeartbeat;

    final QqHdPlayerService.Listener svcListener = new QqHdPlayerService.Listener() {
        public void onPlayerState() {
            ui.post(new Runnable() { public void run() { syncStateFromService(); } });
        }
        public void onPlayerError(final String msg) {
            ui.post(new Runnable() {
                public void run() {
                    try { Toast.makeText(act, msg, Toast.LENGTH_LONG).show(); } catch (Throwable ignore) { }
                    syncStateFromService();
                }
            });
        }
    };

    // =============================================================
    //  Data model & Kugou network
    // =============================================================
    static final class Song {
        String hash = "";
        String hqHash = "";
        String sqHash = "";
        String hiresHash = "";
        long albumId;
        long audioId;
        String title = "";
        String artist = "";
        String album = "";
        String cover = "";
        long durationMs;
    }

    static final class Account {
        String uid = "";
        String token = "";

        boolean ok() {
            return !TextUtils.isEmpty(uid) && !TextUtils.isEmpty(token);
        }
    }

    static final class Playlist {
        String gid = "";
        String name = "";
        String creator = "";
        String cover = "";
        int count;
        int listId;
        int isDef;
        int type;
    }

    // Kugou Concept (Lite) protocol constants used by gateway /v5/url.
    static final String KG_APP_ID = "3116";
    static final String KG_CLIENT_VER = "11520";
    static final String KG_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA";
    static final String KG_KEY_SALT = "185672dd44712f60bb1736df5a377e82";
    static final String KG_UA = "Android15-1070-11520-46-0-DiscoveryDRADProtocol-wifi";

    static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] bs = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bs) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    Account readAccount() { return readAccount(act); }

    static Account readAccount(Context ctx) {
        Account ac = new Account();
        try {
            SharedPreferences info = ctx.getSharedPreferences("LOGINUSERSINFO", Context.MODE_PRIVATE);
            for (Map.Entry<String, ?> e : info.getAll().entrySet()) {
                String k = e.getKey();
                if (k.startsWith("kgopen") && !k.endsWith("img") && !k.endsWith("uid")
                        && e.getValue() instanceof String && ((String) e.getValue()).length() >= 32) {
                    long uid = info.getLong(k + "uid", 0);
                    if (uid <= 0) {
                        uid = ctx.getSharedPreferences("LOGINUSERS", Context.MODE_PRIVATE).getLong(k, 0);
                    }
                    if (uid > 0) {
                        ac.uid = String.valueOf(uid);
                        ac.token = (String) e.getValue();
                    }
                }
            }
            if (!ac.ok()) {
                SharedPreferences h = ctx.getSharedPreferences("kg_login_history_v2", Context.MODE_PRIVATE);
                String raw = h.getString("login_user_list_key", "");
                if (!TextUtils.isEmpty(raw)) {
                    JSONObject o = new JSONObject(raw);
                    JSONArray li = o.optJSONArray("li");
                    if (li != null && li.length() > 0) {
                        JSONObject x = li.optJSONObject(0);
                        long uid = x != null ? x.optLong("uid", 0) : 0;
                        String lt = x != null ? x.optString("lt", "") : "";
                        if (uid > 0 && lt.length() >= 32) {
                            ac.uid = String.valueOf(uid);
                            ac.token = lt;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "read account fail", t);
        }
        return ac;
    }

    String deviceMid() { return deviceMid(act); }

    String readMid() { return deviceMid(act); }

    static String deviceMid(Context ctx) {
        try {
            String aid = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (TextUtils.isEmpty(aid)) aid = "kugou_tablet";
            return md5("kgqqhd:" + aid);
        } catch (Throwable t) {
            return md5("kgqqhd:default");
        }
    }

    // =============================================================
    //  一起听 (rmservice): dfid register + room create/heartbeat/dismiss
    // =============================================================
    static final String RM_PEM_BODY = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB";

    static String toHexUpper(byte[] b) {
        char[] hex = "0123456789ABCDEF".toCharArray();
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    static byte[] aesCbc(int mode, byte[] key, byte[] iv, byte[] input) throws Exception {
        Cipher ci = Cipher.getInstance("AES/CBC/PKCS5Padding");
        ci.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return ci.doFinal(input);
    }

    static byte[] httpPostBytes(String url, Map<String, String> headers, byte[] body) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setDoInput(true);
            c.setUseCaches(false);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            c.setFixedLengthStreamingMode(body.length);
            java.io.OutputStream os = c.getOutputStream();
            os.write(body);
            os.flush();
            os.close();
            int code = c.getResponseCode();
            java.io.InputStream in = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            if (in == null) return null;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 2 * 1024 * 1024) break;
            }
            in.close();
            return bo.toByteArray();
        } catch (Throwable t) {
            Log.w(TAG, "postBytes fail " + url, t);
            return null;
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Throwable ignore) { }
            }
        }
    }

    static String[] readCachedDfid(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE);
            String dfid = sp.getString("rm_dfid", "");
            String mid = sp.getString("rm_mid", "");
            String guid = sp.getString("rm_guid", "");
            if (!TextUtils.isEmpty(dfid) && !TextUtils.isEmpty(mid)) {
                return new String[]{dfid, mid, guid};
            }
        } catch (Throwable ignore) { }
        return null;
    }

    static String[] ensureDfid(Context c, Account ac) {
        String[] cached = readCachedDfid(c);
        if (cached != null) return cached;
        try {
            if (ac == null || !ac.ok()) return null;
            String guid = UUID.randomUUID().toString();
            String mid = new BigInteger(md5(guid), 16).toString();
            String pool = "1234567890abcdefghijklmnopqrstuvwxyz";
            java.util.Random rnd = new java.util.Random();
            StringBuilder kb = new StringBuilder();
            for (int i = 0; i < 6; i++) kb.append(pool.charAt(rnd.nextInt(pool.length())));
            String key = kb.toString();
            String md5key = md5(key);
            byte[] aesKey = md5key.substring(0, 16).getBytes("UTF-8");
            byte[] aesIv = md5key.substring(16, 32).getBytes("UTF-8");

            JSONObject data = new JSONObject();
            data.put("availableRamSize", 4983533568L);
            data.put("availableRomSize", 48114719L);
            data.put("availableSDSize", 48114717L);
            data.put("basebandVer", "");
            data.put("batteryLevel", 100);
            data.put("batteryStatus", 3);
            data.put("brand", Build.BRAND == null ? "Android" : Build.BRAND);
            data.put("buildSerial", "unknown");
            data.put("device", Build.DEVICE == null ? "tablet" : Build.DEVICE);
            data.put("imei", guid);
            data.put("imsi", "");
            data.put("manufacturer", Build.MANUFACTURER == null ? "Android" : Build.MANUFACTURER);
            data.put("uuid", guid);
            data.put("accelerometer", false); data.put("accelerometerValue", "");
            data.put("gravity", false); data.put("gravityValue", "");
            data.put("gyroscope", false); data.put("gyroscopeValue", "");
            data.put("light", false); data.put("lightValue", "");
            data.put("magnetic", false); data.put("magneticValue", "");
            data.put("orientation", false); data.put("orientationValue", "");
            data.put("pressure", false); data.put("pressureValue", "");
            data.put("step_counter", false); data.put("step_counterValue", "");
            data.put("temperature", false); data.put("temperatureValue", "");
            byte[] pt = data.toString().getBytes("UTF-8");
            byte[] dataB64Bytes = Base64.encode(aesCbc(Cipher.ENCRYPT_MODE, aesKey, aesIv, pt), Base64.NO_WRAP);
            String dataB64 = new String(dataB64Bytes, "UTF-8");

            JSONObject rsaPlain = new JSONObject();
            rsaPlain.put("aes", key);
            rsaPlain.put("uid", Long.parseLong(ac.uid));
            rsaPlain.put("token", ac.token);
            byte[] pem = Base64.decode(RM_PEM_BODY, Base64.DEFAULT);
            java.security.PublicKey pk = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(pem));
            Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            rsa.init(Cipher.ENCRYPT_MODE, pk);
            String p = toHexUpper(rsa.doFinal(rsaPlain.toString().getBytes("UTF-8")));

            long now = System.currentTimeMillis() / 1000L;
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("dfid", "-");
            q.put("mid", mid);
            q.put("uuid", "-");
            q.put("appid", KG_APP_ID);
            q.put("clientver", "11440");
            q.put("clienttime", String.valueOf(now));
            q.put("token", ac.token);
            q.put("userid", ac.uid);
            q.put("part", "1");
            q.put("platid", "1");
            q.put("p", p);
            q.put("signature", md5(KG_SALT + rawPairs(q) + dataB64 + KG_SALT));
            String url = "https://userservice.kugou.com/risk/v3/r_register_dev?" + encodeQuery(q);
            Map<String, String> hd = new java.util.HashMap<String, String>();
            hd.put("User-Agent", KG_UA);
            hd.put("dfid", "-");
            hd.put("mid", mid);
            hd.put("clienttime", String.valueOf(now));
            hd.put("kg-rc", "1");
            hd.put("kg-thash", "5d816a0");
            hd.put("kg-rec", "1");
            hd.put("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F");
            hd.put("Content-Type", "application/octet-stream");
            byte[] raw = httpPostBytes(url, hd, dataB64Bytes);
            if (raw == null || raw.length == 0) {
                Log.w(TAG, "dfid register empty");
                return null;
            }
            byte[] dec = aesCbc(Cipher.DECRYPT_MODE, aesKey, aesIv, raw);
            String txt = new String(dec, "UTF-8");
            Log.i(TAG, "dfid register: " + txt);
            JSONObject root = new JSONObject(txt);
            JSONObject d = root.optJSONObject("data");
            String dfid = d != null ? d.optString("dfid", "") : "";
            if (TextUtils.isEmpty(dfid)) return null;
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit()
                    .putString("rm_dfid", dfid).putString("rm_mid", mid).putString("rm_guid", guid).apply();
            return new String[]{dfid, mid, guid};
        } catch (Throwable t) {
            Log.w(TAG, "ensureDfid fail", t);
            return null;
        }
    }

    static String rmCall(String path, JSONObject extraQ, String bodyStr, Account ac, String dfid, String mid, String xRouter) {
        try {
            long now = System.currentTimeMillis() / 1000L;
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("dfid", dfid);
            q.put("mid", mid);
            q.put("uuid", "-");
            q.put("appid", KG_APP_ID);
            q.put("clientver", KG_CLIENT_VER);
            q.put("clienttime", String.valueOf(now));
            q.put("token", ac.token);
            q.put("userid", ac.uid);
            if (extraQ != null) {
                java.util.Iterator<String> it = extraQ.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    q.put(k, String.valueOf(extraQ.opt(k)));
                }
            }
            q.put("signature", md5(KG_SALT + rawPairs(q) + bodyStr + KG_SALT));
            String url = "https://gateway.kugou.com" + path + "?" + encodeQuery(q);
            Map<String, String> hd = new java.util.HashMap<String, String>();
            hd.put("User-Agent", KG_UA);
            hd.put("dfid", dfid);
            hd.put("mid", mid);
            hd.put("clienttime", String.valueOf(now));
            hd.put("kg-rc", "1");
            hd.put("kg-thash", "5d816a0");
            hd.put("kg-rec", "1");
            hd.put("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F");
            hd.put("Content-Type", "application/json");
            hd.put("Accept", "*/*");
            if (!TextUtils.isEmpty(xRouter)) hd.put("x-router", xRouter);
            return httpPostWithHeaders(url, hd, bodyStr.getBytes("UTF-8"));
        } catch (Throwable t) {
            Log.w(TAG, "rmCall fail " + path, t);
            return null;
        }
    }

    static String createTogetherRoom(Context c, Account ac) {
        try {
            if (ac == null || !ac.ok()) return null;
            for (int attempt = 0; attempt < 2; attempt++) {
                String[] df = ensureDfid(c, ac);
                if (df == null) return null;
                JSONObject body = new JSONObject();
                body.put("userid", Long.parseLong(ac.uid));
                body.put("token", ac.token);
                body.put("biz", "1000");
                JSONArray bd = new JSONArray();
                JSONObject lyric = new JSONObject();
                lyric.put("key", "lyric_switch");
                lyric.put("value", 1);
                bd.put(lyric);
                body.put("biz_defined_data", bd);
                JSONObject pt = new JSONObject();
                pt.put("room_privacy", 3);
                pt.put("cp_notice", 1);
                body.put("pass_through_data", pt);
                String resp = rmCall("/rmservice/v1/group/create", null, body.toString(), ac, df[0], df[1], "rmservice.kugou.com");
                Log.i(TAG, "together create: " + resp);
                if (TextUtils.isEmpty(resp)) return null;
                JSONObject root = new JSONObject(resp);
                JSONObject data = root.optJSONObject("data");
                String gid = data != null ? data.optString("groupid", data.optString("group_id", "")) : "";
                if (!TextUtils.isEmpty(gid)) return gid;
                if (attempt == 0 && root.optInt("errcode", 0) == 20028) {
                    c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit()
                            .remove("rm_dfid").remove("rm_mid").remove("rm_guid").apply();
                    continue;
                }
                return null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "createTogetherRoom fail", t);
        }
        return null;
    }

    static String togetherHeartbeat(Context c, Account ac, String gid) {
        try {
            String[] df = readCachedDfid(c);
            if (df == null || ac == null || !ac.ok() || TextUtils.isEmpty(gid)) return null;
            JSONObject body = new JSONObject();
            body.put("groupid", gid);
            body.put("userid", Long.parseLong(ac.uid));
            body.put("token", ac.token);
            body.put("biz", "1000");
            return rmCall("/rmservice/v1/group/heartbeat", null, body.toString(), ac, df[0], df[1], "rmservice.kugou.com");
        } catch (Throwable t) {
            return null;
        }
    }

    static String dismissTogetherRoom(Context c, Account ac, String gid) {
        try {
            String[] df = readCachedDfid(c);
            if (df == null || ac == null || !ac.ok() || TextUtils.isEmpty(gid)) return null;
            JSONObject body = new JSONObject();
            body.put("userid", Long.parseLong(ac.uid));
            body.put("token", ac.token);
            body.put("biz", "1000");
            body.put("groupid", gid);
            return rmCall("/rmservice/v1/group/dismiss", null, body.toString(), ac, df[0], df[1], "rmservice.kugou.com");
        } catch (Throwable t) {
            return null;
        }
    }

    static String http(String url) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(7000);
            c.setReadTimeout(9000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Tablet) AppleWebKit/537.36");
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
                try { c.disconnect(); } catch (Throwable ignore) { }
            }
        }
    }

    static String httpWithHeaders(String url, Map<String, String> headers) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(7000);
            c.setReadTimeout(9500);
            c.setRequestProperty("User-Agent", KG_UA);
            c.setRequestProperty("Accept", "*/*");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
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
                try { c.disconnect(); } catch (Throwable ignore) { }
            }
        }
    }

    static ArrayList<String> fetchDanmaku(final Context c, final Song s) {
        ArrayList<String> out = new ArrayList<String>();
        if (s == null || TextUtils.isEmpty(s.hash)) return out;
        try {
            Account ac = readAccount(c);
            String uid = ac.ok() ? ac.uid : "0";
            String token = ac.ok() ? ac.token : "";
            String mid = deviceMid(c);
            String dfid = "-";
            String[] cached = readCachedDfid(c);
            if (cached != null && !TextUtils.isEmpty(cached[0])) dfid = cached[0];
            String ct = String.valueOf(System.currentTimeMillis() / 1000L);
            String key = md5(KG_APP_ID + KG_SALT + KG_CLIENT_VER + ct);
            StringBuilder u = new StringBuilder("http://m.comment.service.kugou.com/index.php?");
            u.append("r=comments/getCommentWithLike");
            u.append("&code=articulossong");
            u.append("&extdata=").append(Uri.encode(s.hash.toLowerCase()));
            u.append("&childrenname=").append(Uri.encode(s.title == null ? "" : s.title));
            u.append("&mixsongid=").append(s.audioId);
            u.append("&p=1&pagesize=30&ver=1.02");
            u.append("&appid=").append(KG_APP_ID);
            u.append("&clientver=").append(KG_CLIENT_VER);
            u.append("&mid=").append(Uri.encode(mid));
            u.append("&dfid=").append(Uri.encode(dfid));
            u.append("&uuid=-");
            u.append("&kugouid=").append(Uri.encode(uid));
            u.append("&clienttoken=").append(Uri.encode(token));
            u.append("&clienttime=").append(ct);
            u.append("&key=").append(key);
            HashMap<String, String> headers = new HashMap<String, String>();
            headers.put("x-router", "m.comment.service.kugou.com");
            headers.put("mid", mid);
            String txt = httpWithHeaders(u.toString(), headers);
            if (TextUtils.isEmpty(txt)) return out;
            JSONObject root = new JSONObject(txt);
            JSONArray list = root.optJSONArray("list");
            if (list == null) return out;
            HashSet<String> seen = new HashSet<String>();
            for (int i = 0; i < list.length() && out.size() < 24; i++) {
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                String content = o.optString("content", "");
                content = content.replace("\r", " ").replace("\n", " ").trim();
                while (content.contains("  ")) content = content.replace("  ", " ");
                if (content.length() < 2) continue;
                if (content.length() > 48) content = content.substring(0, 47) + "\u2026";
                if (seen.add(content)) out.add(content);
            }
        } catch (Throwable t) {
            Log.w(TAG, "fetchDanmaku fail", t);
        }
        return out;
    }

    void loadDanmakuIfNeeded(final Song s) {
        if (s == null || TextUtils.isEmpty(s.hash)) return;
        final String h = s.hash.toLowerCase();
        if (h.equals(danmakuHash)) return;
        danmakuHash = h;
        danmakuTexts.clear();
        if (danmakuView != null) danmakuView.setTexts(danmakuTexts);
        final ArrayList<String> request = new ArrayList<String>();
        request.add(h);
        final Song song = s;
        new Thread(new Runnable() {
            public void run() {
                final ArrayList<String> list = fetchDanmaku(act, song);
                ui.post(new Runnable() {
                    public void run() {
                        if (!h.equals(danmakuHash)) return;
                        danmakuTexts.clear();
                        danmakuTexts.addAll(list);
                        if (danmakuView != null) danmakuView.setTexts(danmakuTexts);
                    }
                });
            }
        }, "kg-danmaku").start();
    }

    static Song parseSong(JSONObject o) {
        try {
            Song s = new Song();
            s.hash = o.optString("hash", "");
            s.hqHash = o.optString("320hash", "");
            if (TextUtils.isEmpty(s.hqHash)) s.hqHash = o.optString("hqhash", "");
            s.sqHash = o.optString("sqhash", "");
            if (TextUtils.isEmpty(s.sqHash)) s.sqHash = o.optString("sqfilehash", "");
            s.hiresHash = o.optString("ResFileHash", "");
            if (TextUtils.isEmpty(s.hiresHash)) s.hiresHash = o.optString("resfilehash", "");
            if (TextUtils.isEmpty(s.hiresHash)) s.hiresHash = o.optString("hash_high", "");
            if (TextUtils.isEmpty(s.hiresHash)) s.hiresHash = o.optString("hash_hires", "");
            if (TextUtils.isEmpty(s.hiresHash)) s.hiresHash = o.optString("hireshash", "");
            s.albumId = o.optLong("album_id", 0);
            s.audioId = o.optLong("album_audio_id", 0);
            if (s.audioId <= 0) s.audioId = o.optLong("audio_id", 0);
            String name = o.optString("songname", "");
            if (TextUtils.isEmpty(name)) name = o.optString("songName", "");
            String fn = o.optString("filename", "");
            if (TextUtils.isEmpty(name)) {
                if (!TextUtils.isEmpty(fn)) {
                    int p = fn.indexOf(" - ");
                    name = p > 0 && p + 3 < fn.length() ? fn.substring(p + 3) : fn;
                } else name = "未知歌曲";
            }
            s.title = name;
            s.artist = o.optString("singername", "");
            if (TextUtils.isEmpty(s.artist)) s.artist = o.optString("author_name", "未知歌手");
            s.album = o.optString("album_name", "");
            long dur = o.optLong("duration", 0);
            if (dur <= 0) dur = o.optLong("timelength", 0) / 1000;
            s.durationMs = dur > 1000 ? dur : dur * 1000;
            try {
                JSONObject tp = o.optJSONObject("trans_param");
                if (tp != null) {
                    String cov = tp.optString("union_cover", "");
                    if (!TextUtils.isEmpty(cov)) s.cover = cov.replace("{size}", "400");
                }
            } catch (Throwable ignore) { }
            if (TextUtils.isEmpty(s.cover)) {
                String img = o.optString("imgUrl", "");
                if (!TextUtils.isEmpty(img)) s.cover = img.replace("{size}", "240");
            }
            return TextUtils.isEmpty(s.hash) ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    static List<Song> searchSongs(final String kw, final int pagesize) {
        ArrayList<Song> out = new ArrayList<Song>();
        try {
            String u = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword="
                    + Uri.encode(kw) + "&page=1&pagesize=" + pagesize + "&showtype=1";
            String txt = http(u);
            if (txt == null) return out;
            JSONObject root = new JSONObject(txt);
            JSONObject data = root.optJSONObject("data");
            if (data == null) return out;
            JSONArray arr = data.optJSONArray("info");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                Song s = parseSong(arr.optJSONObject(i));
                if (s != null) out.add(s);
            }
        } catch (Throwable t) {
            Log.w(TAG, "search fail", t);
        }
        return out;
    }

    static final class PlaySource {
        String url = "";
        String quality = "128";
    }

    static final class VipInfo {
        boolean active;
        String label = "普通用户";
        String expire = "";
        String productType = "";
    }

    static final String HD_PREF = "kg_hd_prefs";
    static final String K_QUALITY = "quality";
    static final String Q_128 = "128", Q_320 = "320", Q_FLAC = "flac", Q_HIRES = "hires";
    static final String K_DANMAKU_ON = "danmaku_on";
    static final String K_DANMAKU_COLOR = "danmaku_color";
    static final String K_STATUS_LYRIC = "status_lyric";
    static final String K_STATUS_LYRIC_LOCK = "status_lyric_lock";

    static boolean readDanmakuEnabled(Context c) {
        try {
            return c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getBoolean(K_DANMAKU_ON, true);
        } catch (Throwable ignore) { }
        return true;
    }

    static void saveDanmakuEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putBoolean(K_DANMAKU_ON, on).apply();
        } catch (Throwable ignore) { }
    }

    static int readDanmakuColor(Context c) {
        try {
            return c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getInt(K_DANMAKU_COLOR, 0xFFFFFFFF);
        } catch (Throwable ignore) { }
        return 0xFFFFFFFF;
    }

    static void saveDanmakuColor(Context c, int color) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putInt(K_DANMAKU_COLOR, color).apply();
        } catch (Throwable ignore) { }
    }

    static boolean readStatusLyric(Context c) {
        try {
            return c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getBoolean(K_STATUS_LYRIC, true);
        } catch (Throwable ignore) { }
        return true;
    }

    static void saveStatusLyric(Context c, boolean on) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putBoolean(K_STATUS_LYRIC, on).apply();
        } catch (Throwable ignore) { }
    }

    static boolean readStatusLyricLock(Context c) {
        try {
            return c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getBoolean(K_STATUS_LYRIC_LOCK, false);
        } catch (Throwable ignore) { }
        return false;
    }

    static void saveStatusLyricLock(Context c, boolean locked) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putBoolean(K_STATUS_LYRIC_LOCK, locked).apply();
        } catch (Throwable ignore) { }
    }

    static String readQuality(Context c) {
        try {
            String q = c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getString(K_QUALITY, Q_320);
            if (Q_128.equals(q) || Q_320.equals(q) || Q_FLAC.equals(q) || Q_HIRES.equals(q)) return q;
        } catch (Throwable ignore) { }
        return Q_320;
    }

    static void saveQuality(Context c, String q) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putString(K_QUALITY, q).apply();
        } catch (Throwable ignore) { }
    }

    static final String K_PLAY_MODE = "play_mode";
    static final String MODE_ORDER = "order", MODE_SHUFFLE = "shuffle", MODE_SINGLE = "single";

    static String readPlayMode(Context c) {
        try {
            String m = c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).getString(K_PLAY_MODE, MODE_ORDER);
            if (MODE_ORDER.equals(m) || MODE_SHUFFLE.equals(m) || MODE_SINGLE.equals(m)) return m;
        } catch (Throwable ignore) { }
        return MODE_ORDER;
    }

    static void savePlayMode(Context c, String m) {
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit().putString(K_PLAY_MODE, m).apply();
        } catch (Throwable ignore) { }
    }

    static String playModeLabel(String m) {
        if (MODE_SHUFFLE.equals(m)) return "\u968f\u673a";
        if (MODE_SINGLE.equals(m)) return "\u5355\u66f2";
        return "\u987a\u5e8f";
    }

    static String qualityLabel(String q) {
        if (Q_HIRES.equals(q)) return "Hi-Res";
        if (Q_FLAC.equals(q)) return "\u65e0\u635f FLAC";
        if (Q_320.equals(q)) return "\u9ad8\u54c1 320K";
        return "\u6807\u51c6 128K";
    }

    static String qualityShort(String q) {
        if (Q_HIRES.equals(q)) return "Hi-Res";
        if (Q_FLAC.equals(q)) return "FLAC";
        if (Q_320.equals(q)) return "320K";
        return "128K";
    }

    static VipInfo getVipCached(Context c, String uid) {
        try {
            SharedPreferences sp = c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE);
            if (!uid.equals(sp.getString("vip_uid", ""))) return null;
            long at = sp.getLong("vip_at", 0L);
            if (at <= 0 || System.currentTimeMillis() - at > 5 * 60 * 1000L) return null;
            VipInfo v = new VipInfo();
            v.active = sp.getBoolean("vip_active", false);
            v.label = sp.getString("vip_label", "普通用户");
            v.expire = sp.getString("vip_expire", "");
            v.productType = sp.getString("vip_product", "");
            return v;
        } catch (Throwable t) {
            return null;
        }
    }

    static void saveVipCache(Context c, String uid, VipInfo v) {
        if (v == null) return;
        try {
            c.getSharedPreferences(HD_PREF, Context.MODE_PRIVATE).edit()
                    .putString("vip_uid", uid)
                    .putBoolean("vip_active", v.active)
                    .putString("vip_label", v.label)
                    .putString("vip_expire", v.expire)
                    .putString("vip_product", v.productType)
                    .putLong("vip_at", System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignore) { }
    }

    static String shortExpire(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.length() >= 16 && s.charAt(4) == '-' && s.charAt(7) == '-') return s.substring(5, 16);
        return s;
    }

    static VipInfo fetchVip(Account ac, String mid) {
        if (ac == null || !ac.ok()) return null;
        try {
            long now = System.currentTimeMillis() / 1000L;
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("appid", KG_APP_ID);
            q.put("clientver", KG_CLIENT_VER);
            q.put("clienttime", String.valueOf(now));
            q.put("dfid", "-");
            q.put("mid", mid);
            q.put("uuid", mid);
            q.put("token", ac.token);
            q.put("userid", ac.uid);
            q.put("busi_type", "concept");
            q.put("opt_product_types", "dvip,qvip,wvip");
            StringBuilder pairs = new StringBuilder();
            for (Map.Entry<String, String> e : q.entrySet()) {
                pairs.append(e.getKey()).append('=').append(e.getValue());
            }
            q.put("signature", md5(KG_SALT + pairs.toString() + KG_SALT));
            StringBuilder url = new StringBuilder("https://kugouvip.kugou.com/v1/get_union_vip?");
            boolean first = true;
            for (Map.Entry<String, String> e : q.entrySet()) {
                if (!first) url.append('&');
                first = false;
                url.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8"))
                        .append('=')
                        .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
            }
            Map<String, String> hd = new TreeMap<String, String>();
            hd.put("User-Agent", KG_UA);
            hd.put("dfid", "-");
            hd.put("mid", mid);
            hd.put("clienttime", String.valueOf(now));
            hd.put("kg-rc", "1");
            String txt = httpWithHeaders(url.toString(), hd);
            if (txt == null) return null;
            JSONObject root = new JSONObject(txt);
            if (root.optInt("status", 0) != 1) {
                Log.w(TAG, "vip status=" + root.optInt("status", 0));
                return null;
            }
            JSONObject d = root.optJSONObject("data");
            if (d == null) d = root;
            VipInfo v = new VipInfo();
            JSONArray bv = d.optJSONArray("busi_vip");
            String[] types = {"svip", "wvip", "tvip", "qvip", "dvip"};
            String[] labels = {"\u8c6a\u534e VIP", "W \u4f1a\u5458", "\u7545\u542c VIP", "Q \u4f1a\u5458", "\u65e5\u5361\u4f1a\u5458"};
            int best = 99;
            JSONObject hit = null;
            String hitType = "", hitLabel = "";
            if (bv != null) {
                for (int i = 0; i < bv.length(); i++) {
                    JSONObject x = bv.optJSONObject(i);
                    if (x == null || x.optInt("is_vip", 0) != 1) continue;
                    String pt = x.optString("product_type", "");
                    for (int k = 0; k < types.length; k++) {
                        if (types[k].equals(pt) && k < best) {
                            best = k; hit = x; hitType = pt; hitLabel = labels[k];
                        }
                    }
                }
            }
            if (hit != null) {
                v.active = true;
                v.label = hitLabel;
                v.productType = hitType;
                v.expire = shortExpire(hit.optString("vip_end_time", ""));
            } else {
                int vt = d.optInt("vip_type", 0);
                if (vt != 0 && vt != 5) {
                    v.active = true;
                    v.label = "\u97f3\u4e50\u4f1a\u5458";
                    v.expire = shortExpire(d.optString("vip_end_time", ""));
                } else {
                    v.active = false;
                    v.label = "\u666e\u901a\u7528\u6237";
                    v.expire = "";
                }
            }
            Log.i(TAG, "vip " + ac.uid + " -> " + v.label + " " + v.expire + " active=" + v.active);
            return v;
        } catch (Throwable t) {
            Log.w(TAG, "vip fail", t);
            return null;
        }
    }

    static void fetchResHashes(Song s, Account ac, String mid) {
        if (s == null || ac == null || !ac.ok() || TextUtils.isEmpty(s.hash)) return;
        try {
            long now = System.currentTimeMillis() / 1000L;
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("appid", KG_APP_ID);
            q.put("clientver", KG_CLIENT_VER);
            q.put("clienttime", String.valueOf(now));
            q.put("dfid", "-");
            q.put("mid", mid);
            q.put("uuid", mid);
            q.put("token", ac.token);
            q.put("userid", ac.uid);
            q.put("plat", "1");
            JSONObject body = new JSONObject();
            body.put("appid", Integer.parseInt(KG_APP_ID));
            body.put("area_code", 1);
            body.put("behavior", "play");
            body.put("clientver", Integer.parseInt(KG_CLIENT_VER));
            body.put("need_hash_offset", 1);
            body.put("relate", 1);
            body.put("support_verify", 1);
            JSONArray res = new JSONArray();
            JSONObject r0 = new JSONObject();
            r0.put("type", "audio");
            r0.put("page_id", 0);
            r0.put("hash", s.hash.toLowerCase());
            r0.put("album_id", s.albumId);
            res.put(r0);
            body.put("resource", res);
            JSONArray qs = new JSONArray();
            qs.put("128"); qs.put("320"); qs.put("flac"); qs.put("high");
            body.put("qualities", qs);
            String bodyStr = body.toString();
            q.put("signature", md5(KG_SALT + rawPairs(q) + bodyStr + KG_SALT));
            String url = "https://gateway.kugou.com/v2/get_res_privilege/lite?" + encodeQuery(q);
            Map<String, String> hd = new java.util.HashMap<String, String>();
            hd.put("User-Agent", KG_UA);
            hd.put("x-router", "media.store.kugou.com");
            hd.put("dfid", "-");
            hd.put("mid", mid);
            hd.put("clienttime", String.valueOf(now));
            hd.put("kg-rc", "1");
            hd.put("Content-Type", "application/json");
            String txt = httpPostWithHeaders(url, hd, bodyStr.getBytes("UTF-8"));
            if (TextUtils.isEmpty(txt)) return;
            JSONObject root = new JSONObject(txt);
            JSONArray data = root.optJSONArray("data");
            if (data == null || data.length() == 0) return;
            JSONObject d0 = data.optJSONObject(0);
            if (d0 == null) return;
            JSONArray rg = d0.optJSONArray("relate_goods");
            if (rg == null) return;
            for (int i = 0; i < rg.length(); i++) {
                JSONObject g = rg.optJSONObject(i);
                if (g == null) continue;
                String h = g.optString("hash", "");
                if (TextUtils.isEmpty(h)) continue;
                int br = g.optInt("bitrate", 0);
                int lv = g.optInt("level", 0);
                String qual = g.optString("quality", "").toLowerCase();
                if (lv >= 6 || br >= 1400 || "high".equals(qual) || "hires".equals(qual)) {
                    if (TextUtils.isEmpty(s.hiresHash)) s.hiresHash = h;
                } else if (lv == 5 || "flac".equals(qual) || br > 320) {
                    if (TextUtils.isEmpty(s.sqHash)) s.sqHash = h;
                } else if (lv == 4 || "320".equals(qual) || br > 128) {
                    if (TextUtils.isEmpty(s.hqHash)) s.hqHash = h;
                }
            }
            Log.i(TAG, "res hashes " + s.title + " hires=" + (!TextUtils.isEmpty(s.hiresHash)) + " flac=" + (!TextUtils.isEmpty(s.sqHash)));
        } catch (Throwable t) {
            Log.w(TAG, "fetchResHashes fail", t);
        }
    }

    static PlaySource resolvePlaySource(Song s, Account ac, String mid, String want) {
        PlaySource out = new PlaySource();
        boolean logged = ac != null && ac.ok();
        String w = want == null ? Q_128 : want;
        if (!logged) w = Q_128;
        if (Q_HIRES.equals(w)) {
            if (TextUtils.isEmpty(s.hiresHash)) fetchResHashes(s, ac, mid);
            if (!TextUtils.isEmpty(s.hiresHash)) {
                String u = playUrlV5(s.hiresHash, "high", s, ac, mid);
                if (!TextUtils.isEmpty(u)) { out.url = u; out.quality = Q_HIRES; return out; }
            }
            w = Q_FLAC; // this track has no Hi-Res, fall back to lossless
        }
        if (Q_FLAC.equals(w)) {
            if (TextUtils.isEmpty(s.sqHash)) fetchResHashes(s, ac, mid);
            if (!TextUtils.isEmpty(s.sqHash)) {
                String u = playUrlV5(s.sqHash, Q_FLAC, s, ac, mid);
                if (!TextUtils.isEmpty(u)) { out.url = u; out.quality = Q_FLAC; return out; }
            }
        }
        if ((Q_FLAC.equals(w) || Q_320.equals(w) || Q_HIRES.equals(w)) && !TextUtils.isEmpty(s.hqHash)) {
            String u = playUrlV5(s.hqHash, Q_320, s, ac, mid);
            if (!TextUtils.isEmpty(u)) { out.url = u; out.quality = Q_320; return out; }
        }
        String u = playUrlV5(s.hash, Q_128, s, ac, mid);
        out.url = u == null ? "" : u;
        out.quality = Q_128;
        return out;
    }

    static String resolvePlayUrl(Song s, Account ac, String mid) {
        return resolvePlaySource(s, ac, mid, Q_320).url;
    }

    static String playUrlV5(String hash, String quality, Song s, Account ac, String mid) {
        try {
            if (TextUtils.isEmpty(hash)) return null;
            long now = System.currentTimeMillis() / 1000L;
            boolean logged = ac != null && ac.ok();
            String uid = logged ? ac.uid : "0";
            String token = logged ? ac.token : "";
            String h = hash.toLowerCase();
            String key = md5(h + KG_KEY_SALT + KG_APP_ID + mid + uid);
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("album_id", String.valueOf(s.albumId > 0 ? s.albumId : 0));
            q.put("album_audio_id", String.valueOf(s.audioId > 0 ? s.audioId : 0));
            q.put("appid", KG_APP_ID);
            q.put("area_code", "1");
            q.put("behavior", "play");
            q.put("cdnBackup", "1");
            q.put("clienttime", String.valueOf(now));
            q.put("clientver", KG_CLIENT_VER);
            q.put("cmd", "26");
            q.put("dfid", "-");
            q.put("hash", h);
            q.put("IsFreePart", "0");
            q.put("key", key);
            q.put("mid", mid);
            q.put("module", "");
            q.put("page_id", "967177915");
            q.put("pid", "411");
            q.put("pidversion", "3001");
            q.put("ppage_id", "356753938,823673182,967485191");
            q.put("quality", quality);
            q.put("ssa_flag", "is_fromtrack");
            q.put("token", token);
            q.put("userid", uid);
            q.put("uuid", mid);
            q.put("version", KG_CLIENT_VER);
            StringBuilder pairs = new StringBuilder();
            for (Map.Entry<String, String> e : q.entrySet()) {
                pairs.append(e.getKey()).append('=').append(e.getValue());
            }
            q.put("signature", md5(KG_SALT + pairs.toString() + KG_SALT));
            StringBuilder url = new StringBuilder("https://gateway.kugou.com/v5/url?");
            boolean first = true;
            for (Map.Entry<String, String> e : q.entrySet()) {
                if (!first) url.append('&');
                first = false;
                url.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8"))
                        .append('=')
                        .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
            }
            Map<String, String> hd = new TreeMap<String, String>();
            hd.put("User-Agent", KG_UA);
            hd.put("x-router", "trackercdn.kugou.com");
            hd.put("dfid", "-");
            hd.put("mid", mid);
            hd.put("clienttime", String.valueOf(now));
            String txt = httpWithHeaders(url.toString(), hd);
            if (txt == null) return null;
            JSONObject o = new JSONObject(txt);
            if (o.optInt("status", 0) != 1) {
                Log.w(TAG, "v5/url status=" + o.optInt("status", 0) + " err=" + o.optString("error_msg", ""));
                return null;
            }
            String u = "";
            Object uo = o.opt("url");
            if (uo instanceof String) {
                u = (String) uo;
            } else if (uo instanceof JSONArray) {
                JSONArray arr = (JSONArray) uo;
                if (arr.length() > 0) u = arr.optString(0, "");
            }
            if (TextUtils.isEmpty(u)) {
                JSONArray arr = o.optJSONArray("backupUrl");
                if (arr != null && arr.length() > 0) u = arr.optString(0, "");
            }
            Log.i(TAG, "v5/url " + quality + " " + s.title + " -> " + (TextUtils.isEmpty(u) ? "empty" : "ok"));
            return TextUtils.isEmpty(u) ? null : u;
        } catch (Throwable t) {
            Log.w(TAG, "v5/url fail", t);
            return null;
        }
    }

    // =============================================================
    //  Small drawing views
    // =============================================================
    static final int IC_HOME = 0, IC_SEARCH = 1, IC_USER = 2, IC_PLAY = 3, IC_PAUSE = 4,
            IC_PREV = 5, IC_NEXT = 6, IC_BACK = 7, IC_LIST = 8, IC_HEART = 9;

    static final class IconView extends View {
        int icon;
        int color = TEXT;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();

        IconView(Context c, int ic) {
            super(c);
            icon = ic;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void setIcon(int ic) {
            if (icon != ic) { icon = ic; invalidate(); }
        }

        void setColor(int c) {
            if (color != c) { color = c; invalidate(); }
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float cx = w / 2f, cy = h / 2f;
            p.setColor(color);
            p.setStrokeWidth(Math.max(1.8f * getResources().getDisplayMetrics().density, s * 0.075f));
            p.setStyle(Paint.Style.STROKE);
            path.reset();
            switch (icon) {
                case IC_HOME: {
                    float r = s * 0.24f;
                    path.moveTo(cx - r, cy - s * 0.02f);
                    path.lineTo(cx, cy - r * 1.25f);
                    path.lineTo(cx + r, cy - s * 0.02f);
                    path.lineTo(cx + r, cy + r * 0.9f);
                    path.lineTo(cx - r, cy + r * 0.9f);
                    path.close();
                    cv.drawPath(path, p);
                    cv.drawLine(cx - r * 0.28f, cy + r * 0.9f, cx - r * 0.28f, cy + r * 0.25f, p);
                    cv.drawLine(cx + r * 0.28f, cy + r * 0.9f, cx + r * 0.28f, cy + r * 0.25f, p);
                    break;
                }
                case IC_SEARCH: {
                    float r = s * 0.23f;
                    cv.drawCircle(cx - s * 0.06f, cy - s * 0.06f, r, p);
                    cv.drawLine(cx + r * 0.66f, cy + r * 0.66f, cx + s * 0.36f, cy + s * 0.36f, p);
                    break;
                }
                case IC_USER: {
                    cv.drawCircle(cx, cy - s * 0.16f, s * 0.15f, p);
                    RectF rf = new RectF(cx - s * 0.29f, cy + s * 0.04f, cx + s * 0.29f, cy + s * 0.58f);
                    cv.drawArc(rf, 200, 140, false, p);
                    break;
                }
                case IC_PLAY: {
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx - s * 0.18f, cy - s * 0.28f);
                    path.lineTo(cx + s * 0.30f, cy);
                    path.lineTo(cx - s * 0.18f, cy + s * 0.28f);
                    path.close();
                    cv.drawPath(path, p);
                    break;
                }
                case IC_PAUSE: {
                    p.setStyle(Paint.Style.FILL);
                    float bw = s * 0.15f, bh = s * 0.50f;
                    cv.drawRoundRect(cx - bw * 1.35f, cy - bh / 2, cx - bw * 0.25f, cy + bh / 2, bw * 0.25f, bw * 0.25f, p);
                    cv.drawRoundRect(cx + bw * 0.25f, cy - bh / 2, cx + bw * 1.35f, cy + bh / 2, bw * 0.25f, bw * 0.25f, p);
                    break;
                }
                case IC_PREV: {
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx + s * 0.20f, cy - s * 0.25f);
                    path.lineTo(cx - s * 0.18f, cy);
                    path.lineTo(cx + s * 0.20f, cy + s * 0.25f);
                    path.close();
                    cv.drawPath(path, p);
                    cv.drawRoundRect(cx - s * 0.30f, cy - s * 0.25f, cx - s * 0.21f, cy + s * 0.25f, 4, 4, p);
                    break;
                }
                case IC_NEXT: {
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx - s * 0.20f, cy - s * 0.25f);
                    path.lineTo(cx + s * 0.18f, cy);
                    path.lineTo(cx - s * 0.20f, cy + s * 0.25f);
                    path.close();
                    cv.drawPath(path, p);
                    cv.drawRoundRect(cx + s * 0.21f, cy - s * 0.25f, cx + s * 0.30f, cy + s * 0.25f, 4, 4, p);
                    break;
                }
                case IC_BACK: {
                    path.moveTo(cx + s * 0.10f, cy - s * 0.26f);
                    path.lineTo(cx - s * 0.17f, cy);
                    path.lineTo(cx + s * 0.10f, cy + s * 0.26f);
                    cv.drawPath(path, p);
                    break;
                }
                case IC_LIST: {
                    float w2 = s * 0.30f;
                    for (int i = -1; i <= 1; i++) {
                        float y = cy + i * s * 0.21f;
                        cv.drawLine(cx - w2, y, cx + w2, y, p);
                    }
                    break;
                }
                case IC_HEART: {
                    path.moveTo(cx, cy + s * 0.28f);
                    path.cubicTo(cx - s * 0.42f, cy + s * 0.02f, cx - s * 0.32f, cy - s * 0.36f, cx, cy - s * 0.10f);
                    path.cubicTo(cx + s * 0.32f, cy - s * 0.36f, cx + s * 0.42f, cy + s * 0.02f, cx, cy + s * 0.28f);
                    path.close();
                    cv.drawPath(path, p);
                    break;
                }
            }
        }
    }

    static final class CoverView extends View {
        static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(28 * 1024 * 1024) {
            @Override
            protected int sizeOf(String k, Bitmap b) {
                return b == null ? 0 : b.getByteCount();
            }
        };
        static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(4);
        String url = "";
        Bitmap bmp;
        int seedColor = GREEN_DARK;
        float radiusDp = 14;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final RectF rf = new RectF();
        final Rect src = new Rect();
        final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        int reqId;

        CoverView(Context c) {
            super(c);
            tp.setColor(0x66FFFFFF);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTextSize(20 * c.getResources().getDisplayMetrics().density);
        }

        void setRadiusDp(float r) { radiusDp = r; invalidate(); }

        void setCover(final String u) {
            url = u == null ? "" : u;
            bmp = TextUtils.isEmpty(url) ? null : CACHE.get(url);
            seedColor = colorFor(url);
            final int my = ++reqId;
            invalidate();
            if (bmp != null || TextUtils.isEmpty(url)) return;
            POOL.execute(new Runnable() {
                public void run() {
                    Bitmap b = null;
                    try {
                        String s = url;
                        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(s).openConnection();
                        c.setConnectTimeout(6000);
                        c.setReadTimeout(7000);
                        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13)");
                        if (c.getResponseCode() == 200) {
                            java.io.InputStream in = c.getInputStream();
                            b = BitmapFactory.decodeStream(in);
                            in.close();
                        }
                        c.disconnect();
                    } catch (Throwable ignore) { }
                    if (b != null) CACHE.put(url, b);
                    final Bitmap fb = b;
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        public void run() {
                            if (my == reqId && fb != null) {
                                bmp = fb;
                                invalidate();
                            }
                        }
                    });
                }
            });
        }

        static int colorFor(String u) {
            int h = TextUtils.isEmpty(u) ? 17 : u.hashCode();
            int[] palette = {0xFF2F6B5B, 0xFF38546E, 0xFF6B4B3E, 0xFF4B3D62, 0xFF3E6450, 0xFF5A4A2E};
            return palette[Math.abs(h) % palette.length];
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = radiusDp * getResources().getDisplayMetrics().density;
            rf.set(0, 0, w, h);
            Path path = new Path();
            path.addRoundRect(rf, r, r, Path.Direction.CW);
            cv.save();
            cv.clipPath(path);
            if (bmp != null) {
                float bw = bmp.getWidth(), bh = bmp.getHeight();
                float scale = Math.max(w / bw, h / bh);
                float sw = w / scale, sh = h / scale;
                float left = (bw - sw) / 2f, top = (bh - sh) / 2f;
                src.set((int) left, (int) top, (int) (left + sw), (int) (top + sh));
                cv.drawBitmap(bmp, src, rf, p);
            } else {
                p.setShader(new LinearGradient(0, 0, w, h, new int[]{seedColor, ParallelManager.blend(seedColor, 0xFF000000, 0.55f)}, null, Shader.TileMode.CLAMP));
                cv.drawRect(0, 0, w, h, p);
                p.setShader(null);
                cv.drawText("\u266a", w / 2f, h / 2f + tp.getTextSize() * 0.35f, tp);
            }
            cv.restore();
        }
    }

    static final class Badge extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Badge(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            p.setShader(new LinearGradient(0, 0, w, h, new int[]{GREEN, GREEN_DARK}, null, Shader.TileMode.CLAMP));
            cv.drawRoundRect(new RectF(0, 0, w, h), h * 0.30f, h * 0.30f, p);
            p.setShader(null);
            p.setColor(0xFFFFFFFF);
            p.setStyle(Paint.Style.FILL);
            Path path = new Path();
            float cx = w / 2f, cy = h / 2f, s = Math.min(w, h);
            path.moveTo(cx - s * 0.12f, cy - s * 0.20f);
            path.lineTo(cx + s * 0.20f, cy);
            path.lineTo(cx - s * 0.12f, cy + s * 0.20f);
            path.close();
            cv.drawPath(path, p);
        }
    }

    static final class DashLineView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;

        DashLineView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 0.55f * d));
            p.setPathEffect(new android.graphics.DashPathEffect(new float[]{Math.max(4f, 3.2f * d), Math.max(3f, 2.6f * d)}, 0f));
        }

        void setColor(int color) {
            p.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float y = getHeight() / 2f;
            cv.drawLine(0, y, getWidth(), y, p);
        }
    }

    static final class DanmakuView extends View {
        static final class Item {
            String text;
            float x, y, w, speed;
        }

        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d, ts;
        final ArrayList<Item> items = new ArrayList<Item>();
        final ArrayList<String> texts = new ArrayList<String>();
        final ArrayList<Integer> bag = new ArrayList<Integer>();
        final java.util.Random rnd = new java.util.Random();
        int color = 0xFFFFFFFF;
        boolean drawEnabled = true, running = false, ticking = false;
        long lastTick, lastSpawn;
        int laneCursor;
        final Runnable ticker = new Runnable() {
            public void run() {
                tick();
            }
        };

        DanmakuView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            ts = 15f * c.getResources().getDisplayMetrics().scaledDensity;
            p.setTextSize(ts);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setColor(color);
            p.setShadowLayer(3.5f * d, 0, 1.2f * d, 0xB3000000);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setColor(int c) {
            color = c;
            p.setColor(c);
            invalidate();
        }

        void setDrawEnabled(boolean on) {
            drawEnabled = on;
            if (!on) items.clear();
            invalidate();
            syncTicker();
        }

        void setRunning(boolean on) {
            running = on;
            if (!on) {
                items.clear();
                lastSpawn = 0;
            }
            syncTicker();
        }

        void setTexts(List<String> list) {
            texts.clear();
            bag.clear();
            items.clear();
            if (list != null) {
                for (int i = 0; i < list.size(); i++) {
                    if (!TextUtils.isEmpty(list.get(i))) texts.add(list.get(i));
                }
            }
            lastSpawn = 0;
            invalidate();
            syncTicker();
        }

        void syncTicker() {
            if (running && drawEnabled && texts.size() > 0 && getVisibility() == VISIBLE && isAttachedToWindow() && isShown()) {
                if (!ticking) {
                    ticking = true;
                    lastTick = 0;
                    postDelayed(ticker, 30);
                }
            } else if (!running || !drawEnabled || texts.size() == 0) {
                ticking = false;
                removeCallbacks(ticker);
            }
        }

        String nextText() {
            if (texts.isEmpty()) return null;
            if (bag.isEmpty()) {
                for (int i = 0; i < texts.size(); i++) bag.add(i);
            }
            int k = rnd.nextInt(bag.size());
            int idx = bag.remove(k);
            return texts.get(idx);
        }

        int laneCount() {
            int h = getHeight();
            if (h <= 0) return 3;
            int band = (int) Math.min(h * 0.52f, 196f * d);
            return Math.max(2, Math.min(6, band / Math.max(1, (int) (40f * d))));
        }

        void spawn() {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            String text = nextText();
            if (text == null) return;
            int lanes = laneCount();
            int band = (int) Math.min(h * 0.52f, 196f * d);
            int laneH = Math.max(1, band / lanes);
            int lane = laneCursor++ % lanes;
            Item it = new Item();
            it.text = text;
            it.w = p.measureText(text);
            it.x = w + 8f * d;
            it.y = 12f * d + lane * laneH + ts;
            it.speed = (68f + rnd.nextInt(40)) * d;
            items.add(it);
        }

        void tick() {
            if (!running || !drawEnabled || getVisibility() != VISIBLE || !isAttachedToWindow() || !isShown()) {
                ticking = false;
                return;
            }
            long now = SystemClock.uptimeMillis();
            float dt = lastTick == 0 ? 0.03f : Math.min(0.08f, (now - lastTick) / 1000f);
            lastTick = now;
            if (!texts.isEmpty() && (lastSpawn == 0 || now - lastSpawn >= 1150)) {
                spawn();
                lastSpawn = now;
            }
            for (int i = items.size() - 1; i >= 0; i--) {
                Item it = items.get(i);
                it.x -= it.speed * dt;
                if (it.x + it.w < -10f * d) items.remove(i);
            }
            invalidate();
            postDelayed(ticker, 33);
        }

        boolean hitTest(float x, float y) {
            for (int i = items.size() - 1; i >= 0; i--) {
                Item it = items.get(i);
                if (x >= it.x - 4f * d && x <= it.x + it.w + 4f * d
                        && y >= it.y - ts && y <= it.y + 6f * d) return true;
            }
            return false;
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (!drawEnabled) return;
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                cv.drawText(it.text, it.x, it.y, p);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            ticking = false;
            removeCallbacks(ticker);
            super.onDetachedFromWindow();
        }
    }

    // =============================================================
    //  Shell construction
    // =============================================================
    public QqHdShell(Activity a) {
        super(a);
        act = a;
        d = a.getResources().getDisplayMetrics().density;
        initThemeStatic(a);
        setBackgroundColor(BG);
        setClickable(true);
        try {
            if (Build.VERSION.SDK_INT >= 30 && a != null && a.getWindow() != null) {
                android.view.WindowInsetsController wic = a.getWindow().getInsetsController();
                if (wic != null) {
                    wic.setSystemBarsAppearance(0,
                            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            }
        } catch (Throwable ignore) { }
        padTop = statusBarHeight(a) + dp(8);
        padBottom = dp(8);
        try {
            if (Build.VERSION.SDK_INT >= 24 && a != null && !a.isFinishing()) {
                a.setRequestedOrientation(isMulti() ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR);
            }
        } catch (Throwable ignore) { }
        buildRoot();
        buildHomePage();
        buildSearchPage();
        buildMinePage();
        buildPlaylistPage();
        buildBottomNav();
        buildMiniBar();
        buildPlayerOverlay();
        selectTab(0);
        layoutMode(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        startTick();
        loadHome();
        attachServiceListener();
        Log.i(TAG, "QqHdShell built");
    }

    void attachServiceListener() {
        QqHdPlayerService.setListener(svcListener);
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && svc.current != null) {
            syncStateFromService();
            showMini(true);
        }
        startTick();
    }

    static int statusBarHeight(Context c) {
        try {
            int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return c.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignore) { }
        return 0;
    }

    boolean isMulti() {
        try {
            return Build.VERSION.SDK_INT >= 24 && act != null && !act.isFinishing() && act.isInMultiWindowMode();
        } catch (Throwable t) { return false; }
    }

    int dp(float v) { return (int) (v * d + 0.5f); }

    LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }
    FrameLayout.LayoutParams flp(int w, int h) { return new FrameLayout.LayoutParams(w, h); }
    FrameLayout.LayoutParams flp(int w, int h, int grav) { return new FrameLayout.LayoutParams(w, h, grav); }

    LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.leftMargin = l; p.topMargin = t; p.rightMargin = r; p.bottomMargin = b;
        return p;
    }

    FrameLayout.LayoutParams fmargins(FrameLayout.LayoutParams p, int l, int t, int r, int b) {
        p.leftMargin = l; p.topMargin = t; p.rightMargin = r; p.bottomMargin = b;
        return p;
    }

    TextView tv(String s, float sp, int color, int style) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (style != 0) t.setTypeface(android.graphics.Typeface.DEFAULT, style);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }

    void bg(View v, int color, float radiusDp) {
        v.setBackground(ParallelManager.pill(act, color, radiusDp));
    }

    View space(int h) {
        View v = new View(act);
        v.setLayoutParams(lp(1, h));
        return v;
    }

    void addClicks(View v, final Runnable r) {
        v.setClickable(true);
        v.setOnClickListener(new OnClickListener() {
            public void onClick(View x) { r.run(); }
        });
    }

    void buildRoot() {
        sideBox = new FrameLayout(act);
        GradientDrawable sbg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{ParallelManager.blend(0xFF101216, GREEN, 0.24f),
                        ParallelManager.blend(BG, GREEN, 0.18f),
                        ParallelManager.blend(0xFF08090C, GREEN, 0.10f)});
        sideBox.setBackground(sbg);
        addView(sideBox, flp(dp(92), ViewGroup.LayoutParams.MATCH_PARENT));

        navIndicator = new View(act);
        GradientDrawable nig = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(GREEN, 0x66), withAlpha(GREEN, 0x22), withAlpha(GREEN, 0x4D)});
        nig.setCornerRadius(dp(19));
        nig.setStroke(dp(1), withAlpha(GREEN, 0x88));
        navIndicator.setBackground(nig);
        navIndicator.setVisibility(View.INVISIBLE);
        sideBox.addView(navIndicator, flp(dp(74), dp(62), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        sidebar = new LinearLayout(act);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setGravity(Gravity.CENTER_HORIZONTAL);
        sidebar.setPadding(0, padTop + dp(10), 0, dp(12));
        sidebar.setBackgroundColor(0x00000000);
        sideBox.addView(sidebar, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Badge logo = new Badge(act);
        sidebar.addView(logo, lp(dp(42), dp(42)));

        TextView brand = tv("\u6982\u5ff5\u7248", 10.5f, SUB, 0);
        brand.setGravity(Gravity.CENTER);
        brand.setPadding(0, dp(6), 0, dp(18));
        sidebar.addView(brand, lp(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] names = {"\u63a8\u8350", "\u641c\u7d22", "\u6211\u7684"};
        int[] icons = {IC_HOME, IC_SEARCH, IC_USER};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(act);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, dp(10), 0, dp(10));
            IconView ic = new IconView(act, icons[i]);
            item.addView(ic, lp(dp(26), dp(26)));
            TextView tx = tv(names[i], 11.5f, SUB, 0);
            tx.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams txl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            txl.topMargin = dp(5);
            item.addView(tx, txl);
            LinearLayout.LayoutParams il = lp(dp(72), dp(66));
            il.topMargin = dp(6);
            sidebar.addView(item, il);
            addClicks(item, new Runnable() { public void run() { selectTab(idx); } });
            navWindows.add(item); navIcons.add(ic); navLabels.add(tx);
        }

        View flex = new View(act);
        sidebar.addView(flex, lp(1, 0, 1f));
        TextView ver = tv("HD", 10f, DIM, 1);
        ver.setGravity(Gravity.CENTER);
        sidebar.addView(ver, lp(dp(40), dp(22)));

        mainWrap = new FrameLayout(act);
        addView(mainWrap, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        contentHost = new FrameLayout(act);
        contentHost.setBackgroundColor(BG);
        FrameLayout.LayoutParams chlp = flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        chlp.bottomMargin = dp(80);
        mainWrap.addView(contentHost, chlp);
    }

    void buildBottomNav() {
        bottomBox = new FrameLayout(act);
        GradientDrawable bbg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{ParallelManager.blend(BG2, GREEN, 0.16f), ParallelManager.blend(BG, GREEN, 0.12f)});
        bottomBox.setBackground(bbg);
        bottomIndicator = new View(act);
        GradientDrawable big = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(GREEN, 0x5C), withAlpha(GREEN, 0x22)});
        big.setCornerRadius(dp(16));
        big.setStroke(dp(1), withAlpha(GREEN, 0x77));
        bottomIndicator.setBackground(big);
        bottomIndicator.setVisibility(View.INVISIBLE);
        bottomBox.addView(bottomIndicator, new FrameLayout.LayoutParams(dp(80), dp(48)));
        bottomNav = new LinearLayout(act);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setGravity(Gravity.CENTER);
        bottomNav.setBackgroundColor(0x00000000);
        bottomNav.setPadding(dp(8), 0, dp(8), padBottom + dp(2));
        String[] names = {"\u63a8\u8350", "\u641c\u7d22", "\u6211\u7684"};
        int[] icons = {IC_HOME, IC_SEARCH, IC_USER};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(act);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            IconView ic = new IconView(act, icons[i]);
            item.addView(ic, lp(dp(24), dp(24)));
            TextView tx = tv(names[i], 10.5f, SUB, 0);
            tx.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams txl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            txl.topMargin = dp(3);
            item.addView(tx, txl);
            bottomNav.addView(item, lp(0, dp(54), 1f));
            addClicks(item, new Runnable() { public void run() { selectTab(idx); } });
            bottomWindows.add(item); bottomIcons.add(ic); bottomLabels.add(tx);
        }
        bottomBox.addView(bottomNav, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addView(bottomBox, flp(ViewGroup.LayoutParams.MATCH_PARENT, dp(62) + padBottom, Gravity.BOTTOM));
    }

    void buildMiniBar() {
        miniWrap = new FrameLayout(act);
        miniBar = new LinearLayout(act);
        miniBar.setOrientation(LinearLayout.HORIZONTAL);
        miniBar.setGravity(Gravity.CENTER_VERTICAL);
        miniBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        bg(miniBar, CARD, 18);
        // subtle top progress line
        FrameLayout card = new FrameLayout(act);
        card.setBackground(ParallelManager.pill(act, CARD, 18));
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(18));
            }
        });
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(8));
        miniCover = new CoverView(act);
        miniCover.setRadiusDp(10);
        row.addView(miniCover, lp(dp(46), dp(46)));
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cl = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl.leftMargin = dp(12); cl.rightMargin = dp(10);
        miniTitle = tv("", 14f, TEXT, 1);
        miniTitle.setMaxLines(1);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniArtist = tv("", 11.5f, SUB, 0);
        miniArtist.setMaxLines(1);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(miniTitle);
        col.addView(miniArtist);
        row.addView(col, cl);
        miniPlay = new IconView(act, IC_PLAY);
        miniPlay.setColor(0xFFFFFFFF);
        FrameLayout miniPlayWrap = glassIconButton(miniPlay, 42, 22, false);
        LinearLayout.LayoutParams mpl = lp(dp(42), dp(42));
        mpl.leftMargin = dp(4);
        row.addView(miniPlayWrap, mpl);
        IconView next = new IconView(act, IC_NEXT);
        next.setColor(0xFFFFFFFF);
        FrameLayout nextWrap = glassIconButton(next, 42, 22, false);
        LinearLayout.LayoutParams nl = lp(dp(42), dp(42));
        nl.leftMargin = dp(10);
        row.addView(nextWrap, nl);
        addClicks(miniPlayWrap, new Runnable() { public void run() { togglePlay(); } });
        addClicks(nextWrap, new Runnable() { public void run() { nextSong(); } });
        miniQueueBtn = tv(playQueueCountLabel(), 11.5f, 0xCCFFFFFF, 1);
        miniQueueBtn.setGravity(Gravity.CENTER);
        miniQueueBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        glassPill(miniQueueBtn, false);
        addClicks(miniQueueBtn, new Runnable() { public void run() { showQueueDialog(); } });
        LinearLayout.LayoutParams mqlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        mqlp.leftMargin = dp(10);
        row.addView(miniQueueBtn, mqlp);
        card.addView(row, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        miniProgress = new ParallelManager.FluidBar(act);
        miniProgress.setEnabled(false);
        miniProgress.setMax(1000);
        miniProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
        miniProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x22FFFFFF));
        miniProgress.setThumbTintList(android.content.res.ColorStateList.valueOf(GREEN));
        card.addView(miniProgress, flp(ViewGroup.LayoutParams.MATCH_PARENT, dp(10), Gravity.BOTTOM));
        FrameLayout.LayoutParams clp2 = flp(ViewGroup.LayoutParams.MATCH_PARENT, dp(62));
        miniWrap.addView(card, fmargins(clp2, dp(14), dp(4), dp(14), dp(6)));
        addClicks(card, new Runnable() { public void run() { if (current != null) openPlayer(); } });
        FrameLayout.LayoutParams wlp = flp(ViewGroup.LayoutParams.MATCH_PARENT, dp(72), Gravity.BOTTOM);
        mainWrap.addView(miniWrap, wlp);
        miniWrap.setVisibility(View.GONE);
    }

    // =============================================================
    //  Home page
    // =============================================================
    void buildHomePage() {
        homePage = new FrameLayout(act);
        homePage.setBackgroundColor(BG);
        homeScroll = new ScrollView(act);
        homeScroll.setVerticalScrollBarEnabled(false);
        homeScroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(28), padTop + dp(8), dp(28), dp(18));

        // header
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hcol = new LinearLayout(act);
        hcol.setOrientation(LinearLayout.VERTICAL);
        TextView hello = tv(greeting(), 27f, TEXT, 1);
        TextView sub = tv("\u53d1\u73b0\u4e13\u5c5e\u4e8e\u4f60\u7684\u597d\u97f3\u4e50", 13f, SUB, 0);
        LinearLayout.LayoutParams sl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = dp(4);
        hcol.addView(hello);
        hcol.addView(sub, sl);
        head.addView(hcol, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout searchPill = new LinearLayout(act);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setPadding(dp(16), 0, dp(18), 0);
        bg(searchPill, CARD, 22);
        IconView si = new IconView(act, IC_SEARCH);
        si.setColor(SUB);
        searchPill.addView(si, lp(dp(18), dp(18)));
        TextView sh = tv("\u641c\u7d22\u6b4c\u66f2\u3001\u6b4c\u624b", 13f, SUB, 0);
        LinearLayout.LayoutParams shl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shl.leftMargin = dp(10);
        searchPill.addView(sh, shl);
        head.addView(searchPill, lp(dp(280), dp(44)));
        addClicks(searchPill, new Runnable() { public void run() { selectTab(1); } });
        root.addView(head);
        root.addView(space(dp(18)));

        // hero card
        FrameLayout hero = new FrameLayout(act);
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ParallelManager.blend(GREEN, 0xFF10141C, 0.34f), ParallelManager.blend(GREEN, 0xFF10141C, 0.20f), 0xFF203048});
        hg.setCornerRadius(dp(24));
        hero.setBackground(hg);
        hero.setClipToOutline(true);
        TextView htag = tv("QQ\u97f3\u4e50 HD \u98ce\u683c \u00b7 \u6982\u5ff5\u7248\u5185\u6838", 11.5f, 0xCCFFFFFF, 0);
        htag.setPadding(dp(28), dp(24), dp(28), dp(4));
        hero.addView(htag);
        TextView htitle = tv("\u6bcf\u65e5\u4e09\u5341\u9996 \u4e13\u5c5e\u63a8\u8350", 26f, 0xFFFFFFFF, 1);
        htitle.setPadding(dp(28), dp(58), dp(28), dp(4));
        hero.addView(htitle);
        TextView hdesc = tv("\u6839\u636e\u4f60\u7684\u542c\u6b4c\u53e3\u5473\uff0c\u6bcf\u5929\u7cbe\u9009\u597d\u6b4c", 13f, 0xCCFFFFFF, 0);
        hdesc.setPadding(dp(28), dp(104), dp(28), dp(4));
        hero.addView(hdesc);
        LinearLayout playNow = new LinearLayout(act);
        playNow.setOrientation(LinearLayout.HORIZONTAL);
        playNow.setGravity(Gravity.CENTER);
        playNow.setPadding(dp(20), 0, dp(20), 0);
        bg(playNow, 0xFFFFFFFF, 22);
        IconView pi = new IconView(act, IC_PLAY);
        pi.setColor(GREEN_DARK);
        playNow.addView(pi, lp(dp(16), dp(16)));
        TextView pnow = tv("\u7acb\u5373\u64ad\u653e", 13f, 0xFF111711, 1);
        LinearLayout.LayoutParams pnl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pnl.leftMargin = dp(6);
        playNow.addView(pnow, pnl);
        FrameLayout.LayoutParams pnlp = flp(dp(132), dp(44), Gravity.BOTTOM | Gravity.END);
        pnlp.rightMargin = dp(26); pnlp.bottomMargin = dp(24);
        hero.addView(playNow, pnlp);
        addClicks(playNow, new Runnable() {
            public void run() {
                if (!homeSongs.isEmpty()) playSong(homeSongs.get(0), homeSongs, 0);
            }
        });
        root.addView(hero, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(188)));
        root.addView(space(dp(24)));

        // categories
        root.addView(sectionTitle("\u4e3a\u4f60\u63a8\u8350", "\u6309\u98ce\u683c\u53d1\u73b0\u597d\u97f3\u4e50"));
        root.addView(space(dp(12)));
        HorizontalScrollView hsv = new HorizontalScrollView(act);
        hsv.setHorizontalScrollBarEnabled(false);
        categoryRow = new LinearLayout(act);
        categoryRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] cats = {"\u534e\u8bed\u6d41\u884c", "\u6c11\u8c23", "\u7535\u5b50", "\u53e4\u98ce", "\u6447\u6eda", "\u514d\u8d39\u4e13\u533a"};
        int[] catColors = {0xFF20504A, 0xFF3A4A62, 0xFF4B3B5E, 0xFF5B4030, 0xFF3D3A46, 0xFF2E5A46};
        for (int i = 0; i < cats.length; i++) {
            final String kw = cats[i];
            FrameLayout card = new FrameLayout(act);
            GradientDrawable cg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{catColors[i], ParallelManager.blend(catColors[i], 0xFF000000, 0.55f)});
            cg.setCornerRadius(dp(18));
            card.setBackground(cg);
            TextView ct = tv(kw, 15f, 0xFFFFFFFF, 1);
            ct.setPadding(dp(16), 0, dp(16), dp(14));
            card.addView(ct, flp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
            TextView num = tv("0" + (i + 1), 11f, 0x99FFFFFF, 0);
            num.setPadding(dp(16), dp(12), 0, 0);
            card.addView(num, flp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
            LinearLayout.LayoutParams cl = lp(dp(150), dp(92));
            if (i > 0) cl.leftMargin = dp(12);
            categoryRow.addView(card, cl);
            addClicks(card, new Runnable() {
                public void run() {
                    String q = "\u514d\u8d39\u4e13\u533a".equals(kw) ? "\u514d\u8d39" : kw;
                    searchEdit.setText(q);
                    selectTab(1);
                    doSearch(q);
                }
            });
        }
        hsv.addView(categoryRow);
        root.addView(hsv, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)));
        root.addView(space(dp(24)));

        // hot list
        root.addView(sectionTitle("\u70ed\u95e8\u597d\u6b4c", "\u4e3a\u4f60\u7cbe\u9009"));
        homeStatus = tv("\u6b63\u5728\u52a0\u8f7d\u2026", 13f, SUB, 0);
        LinearLayout.LayoutParams stl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stl.topMargin = dp(8);
        root.addView(homeStatus, stl);
        homeList = new LinearLayout(act);
        homeList.setOrientation(LinearLayout.VERTICAL);
        root.addView(homeList, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        homeScroll.addView(root);
        homePage.addView(homeScroll, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        contentHost.addView(homePage, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    String greeting() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (h < 6) return "\u591c\u6df1\u4e86";
        if (h < 12) return "\u4e0a\u5348\u597d";
        if (h < 18) return "\u4e0b\u5348\u597d";
        return "\u665a\u4e0a\u597d";
    }

    LinearLayout sectionTitle(String main, String sub) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView m = tv(main, 20f, TEXT, 1);
        row.addView(m);
        TextView s = tv(sub, 12f, DIM, 0);
        LinearLayout.LayoutParams sl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.leftMargin = dp(12);
        row.addView(s, sl);
        return row;
    }

    // =============================================================
    //  Search page
    // =============================================================
    void buildSearchPage() {
        searchPage = new FrameLayout(act);
        searchPage.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(28), padTop + dp(14), dp(28), dp(12));

        TextView st = tv("\u641c\u7d22", 26f, TEXT, 1);
        root.addView(st);
        root.addView(space(dp(12)));

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), 0, dp(10), 0);
        bg(bar, CARD, 24);
        IconView si = new IconView(act, IC_SEARCH);
        si.setColor(SUB);
        bar.addView(si, lp(dp(20), dp(20)));
        searchEdit = new EditText(act);
        searchEdit.setBackgroundColor(0x00000000);
        searchEdit.setTextColor(TEXT);
        searchEdit.setHintTextColor(DIM);
        searchEdit.setHint("\u6b4c\u66f2\u3001\u6b4c\u624b\u3001\u4e13\u8f91");
        searchEdit.setTextSize(14f);
        searchEdit.setSingleLine(true);
        searchEdit.setPadding(dp(10), 0, dp(8), 0);
        searchEdit.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        bar.addView(searchEdit, lp(0, dp(46), 1f));
        TextView btn = tv("\u641c\u7d22", 13f, 0xFF0B1A12, 1);
        btn.setGravity(Gravity.CENTER);
        bg(btn, GREEN, 18);
        bar.addView(btn, lp(dp(64), dp(36)));
        addClicks(btn, new Runnable() { public void run() { triggerSearch(); } });
        searchEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    triggerSearch();
                    return true;
                }
                return false;
            }
        });
        root.addView(bar, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));
        root.addView(space(dp(10)));

        // quick chips
        LinearLayout chips = new LinearLayout(act);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] ks = {"\u5468\u6770\u4f26", "\u6797\u4fca\u6770", "\u9648\u5955\u8fc5", "\u5218\u5fb7\u534e", "\u9093\u7d2b\u68cb", "\u70ed\u6b4c"};
        for (int i = 0; i < ks.length; i++) {
            final String k = ks[i];
            TextView c = tv(k, 12f, SUB, 0);
            c.setGravity(Gravity.CENTER);
            c.setPadding(dp(14), 0, dp(14), 0);
            bg(c, CARD2, 16);
            LinearLayout.LayoutParams cl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            if (i > 0) cl.leftMargin = dp(8);
            chips.addView(c, cl);
            addClicks(c, new Runnable() {
                public void run() {
                    searchEdit.setText(k);
                    doSearch(k);
                }
            });
        }
        HorizontalScrollView chv = new HorizontalScrollView(act);
        chv.setHorizontalScrollBarEnabled(false);
        chv.addView(chips);
        root.addView(chv, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        root.addView(space(dp(6)));
        searchStatus = tv("", 12.5f, SUB, 0);
        root.addView(searchStatus);

        searchScroll = new ScrollView(act);
        searchScroll.setVerticalScrollBarEnabled(false);
        searchResults = new LinearLayout(act);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        searchScroll.addView(searchResults);
        root.addView(searchScroll, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        searchPage.addView(root, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        contentHost.addView(searchPage, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    void triggerSearch() {
        String kw = searchEdit.getText() == null ? "" : searchEdit.getText().toString().trim();
        if (TextUtils.isEmpty(kw)) return;
        try {
            InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchEdit.getWindowToken(), 0);
        } catch (Throwable ignore) { }
        doSearch(kw);
    }

    void doSearch(final String kw) {
        searchStatus.setText("\u6b63\u5728\u641c\u7d22\u201c" + kw + "\u201d\u2026");
        searchResults.removeAllViews();
        new Thread(new Runnable() {
            public void run() {
                final List<Song> list = searchSongs(kw, 24);
                ui.post(new Runnable() {
                    public void run() {
                        searchSongs.clear();
                        searchSongs.addAll(list);
                        searchStatus.setText(list.isEmpty() ? "\u6ca1\u6709\u627e\u5230\u76f8\u5173\u6b4c\u66f2" : "\u5171\u627e\u5230 " + list.size() + " \u9996\u6b4c\u66f2");
                        fillSongList(searchResults, list, false);
                    }
                });
            }
        }, "kg-search").start();
    }

    // =============================================================
    //  Mine page
    // =============================================================
    void buildMinePage() {
        minePage = new FrameLayout(act);
        minePage.setBackgroundColor(BG);
        mineScroll = new ScrollView(act);
        mineScroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(28), padTop + dp(14), dp(28), dp(18));

        TextView title = tv("\u6211\u7684", 26f, TEXT, 1);
        root.addView(title);
        root.addView(space(dp(14)));

        // profile card
        FrameLayout card = new FrameLayout(act);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ParallelManager.blend(GREEN, 0xFF10141C, 0.42f), ParallelManager.blend(GREEN, 0xFF14161C, 0.20f), 0xFF1B2030});
        g.setCornerRadius(dp(22));
        card.setBackground(g);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), dp(20), dp(24), dp(20));
        FrameLayout avatar = new FrameLayout(act);
        bg(avatar, GREEN_DARK, 28);
        Badge mark = new Badge(act);
        FrameLayout.LayoutParams mlp = flp(dp(34), dp(34), Gravity.CENTER);
        avatar.addView(mark, mlp);
        row.addView(avatar, lp(dp(64), dp(64)));
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(18);
        meName = tv("\u672a\u767b\u5f55", 19f, TEXT, 1);
        meDesc = tv("\u70b9\u51fb\u767b\u5f55\u9177\u72d7\u8d26\u53f7\uff0c\u652f\u6301\u4f1a\u5458\u6b4c\u66f2\u4e0e\u9ad8\u97f3\u8d28", 12.5f, 0xCCFFFFFF, 0);
        LinearLayout.LayoutParams dsl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsl.topMargin = dp(6);
        col.addView(meName);
        col.addView(meDesc, dsl);
        row.addView(col, clp);
        card.addView(row);
        root.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(108)));
        root.addView(space(dp(14)));

        meLoginBtn = new LinearLayout(act);
        meLoginBtn.setOrientation(LinearLayout.HORIZONTAL);
        meLoginBtn.setGravity(Gravity.CENTER);
        meLoginBtn.setPadding(dp(18), 0, dp(18), 0);
        meLoginLabel = tv("\u767b\u5f55\u9177\u72d7\u8d26\u53f7", 14.5f, TEXT, 1);
        meLoginBtn.addView(meLoginLabel);
        addClicks(meLoginBtn, new Runnable() {
            public void run() { openLogin(); }
        });
        root.addView(meLoginBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        root.addView(space(dp(20)));

        root.addView(sectionTitle("\u64ad\u653e\u97f3\u8d28", "\u6807\u51c6 / \u9ad8\u54c1 / \u65e0\u635f / Hi-Res"));
        LinearLayout qrow = new LinearLayout(act);
        qrow.setOrientation(LinearLayout.HORIZONTAL);
        qrow.setGravity(Gravity.CENTER_VERTICAL);
        qrow.setPadding(0, dp(10), 0, 0);

        qual128Btn = new LinearLayout(act);
        qual128Btn.setOrientation(LinearLayout.HORIZONTAL);
        qual128Btn.setGravity(Gravity.CENTER);
        qual128T = tv("\u6807\u51c6 128K", 12.5f, TEXT, 1);
        qual128Btn.addView(qual128T);
        addClicks(qual128Btn, new Runnable() { public void run() { setQuality(Q_128); } });
        LinearLayout.LayoutParams q1 = lp(0, dp(42), 1f);
        q1.rightMargin = dp(5);
        qrow.addView(qual128Btn, q1);

        qual320Btn = new LinearLayout(act);
        qual320Btn.setOrientation(LinearLayout.HORIZONTAL);
        qual320Btn.setGravity(Gravity.CENTER);
        qual320T = tv("\u9ad8\u54c1 320K", 12.5f, TEXT, 1);
        qual320Btn.addView(qual320T);
        addClicks(qual320Btn, new Runnable() { public void run() { setQuality(Q_320); } });
        LinearLayout.LayoutParams q2 = lp(0, dp(42), 1f);
        q2.leftMargin = dp(3); q2.rightMargin = dp(3);
        qrow.addView(qual320Btn, q2);

        qualFlacBtn = new LinearLayout(act);
        qualFlacBtn.setOrientation(LinearLayout.HORIZONTAL);
        qualFlacBtn.setGravity(Gravity.CENTER);
        qualFlacT = tv("\u65e0\u635f FLAC", 12.5f, TEXT, 1);
        qualFlacBtn.addView(qualFlacT);
        addClicks(qualFlacBtn, new Runnable() { public void run() { setQuality(Q_FLAC); } });
        LinearLayout.LayoutParams q3 = lp(0, dp(42), 1f);
        q3.leftMargin = dp(3); q3.rightMargin = dp(3);
        qrow.addView(qualFlacBtn, q3);

        qualHiresBtn = new LinearLayout(act);
        qualHiresBtn.setOrientation(LinearLayout.HORIZONTAL);
        qualHiresBtn.setGravity(Gravity.CENTER);
        qualHiresT = tv("Hi-Res", 12.5f, TEXT, 1);
        qualHiresBtn.addView(qualHiresT);
        addClicks(qualHiresBtn, new Runnable() { public void run() { setQuality(Q_HIRES); } });
        LinearLayout.LayoutParams q4 = lp(0, dp(42), 1f);
        q4.leftMargin = dp(5);
        qrow.addView(qualHiresBtn, q4);
        root.addView(qrow);

        qualHint = tv("", 12f, SUB, 0);
        LinearLayout.LayoutParams qhl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qhl.topMargin = dp(8);
        root.addView(qualHint, qhl);
        root.addView(space(dp(20)));

        // status bar / fluid cloud lyric controls
        root.addView(sectionTitle("\u684c\u9762\u6b4c\u8bcd", "\u60ac\u6d6e\u9501\u5b9a / \u901a\u77e5\u63a7\u5236\u533a"));
        LinearLayout stRow = new LinearLayout(act);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        stRow.setGravity(Gravity.CENTER_VERTICAL);
        stRow.setPadding(0, dp(10), 0, 0);
        stLyricToggle = tv("\u6b4c\u8bcd\u5f00\u542f", 12.5f, TEXT, 1);
        stLyricToggle.setGravity(Gravity.CENTER);
        stLyricLock = tv("\u9501\u5b9a", 12.5f, TEXT, 1);
        stLyricLock.setGravity(Gravity.CENTER);
        stLyricUnlock = tv("\u89e3\u9501", 12.5f, TEXT, 1);
        stLyricUnlock.setGravity(Gravity.CENTER);
        addClicks(stLyricToggle, new Runnable() {
            public void run() {
                boolean on = !readStatusLyric(act);
                saveStatusLyric(act, on);
                updateStatusLyricButtons();
                syncDesktopLyricService();
                Toast.makeText(act, on ? "\u684c\u9762\u6b4c\u8bcd\u5df2\u5f00\u542f" : "\u684c\u9762\u6b4c\u8bcd\u5df2\u5173\u95ed", Toast.LENGTH_SHORT).show();
            }
        });
        addClicks(stLyricLock, new Runnable() {
            public void run() {
                saveStatusLyricLock(act, true);
                updateStatusLyricButtons();
                syncDesktopLyricService();
                Toast.makeText(act, "\u684c\u9762\u6b4c\u8bcd\u5df2\u9501\u5b9a", Toast.LENGTH_SHORT).show();
            }
        });
        addClicks(stLyricUnlock, new Runnable() {
            public void run() {
                saveStatusLyricLock(act, false);
                updateStatusLyricButtons();
                syncDesktopLyricService();
                Toast.makeText(act, "\u684c\u9762\u6b4c\u8bcd\u5df2\u89e3\u9501", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams st1 = lp(0, dp(42), 1.25f);
        st1.rightMargin = dp(8);
        stRow.addView(stLyricToggle, st1);
        LinearLayout.LayoutParams st2 = lp(0, dp(42), 0.8f);
        st2.rightMargin = dp(8);
        stRow.addView(stLyricLock, st2);
        stRow.addView(stLyricUnlock, lp(0, dp(42), 0.8f));
        root.addView(stRow);
        TextView stHint = tv("\u64ad\u653e\u65f6\u5728\u684c\u9762\u60ac\u6d6e\u663e\u793a\u6b4c\u8bcd\uff1b\u9501\u5b9a\u540e\u4e0d\u53ef\u62d6\u52a8\u3002\u901a\u77e5 / \u6d41\u4f53\u4e91\u63a7\u5236\u533a\u540c\u6837\u53ef\u5f00\u5173\u4e0e\u9501\u5b9a", 12f, SUB, 0);
        LinearLayout.LayoutParams sthlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sthlp.topMargin = dp(8);
        root.addView(stHint, sthlp);
        updateStatusLyricButtons();
        root.addView(space(dp(20)));

        // theme picker
        root.addView(sectionTitle("\u4e3b\u9898\u989c\u8272", "\u70b9\u51fb\u5373\u65f6\u5207\u6362"));
        HorizontalScrollView themeScroll = new HorizontalScrollView(act);
        themeScroll.setHorizontalScrollBarEnabled(false);
        themeRow = new LinearLayout(act);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        themeRow.setPadding(0, dp(12), 0, dp(2));
        themeScroll.addView(themeRow);
        buildThemeSwatches();
        root.addView(themeScroll, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(space(dp(20)));

        // account playlists
        LinearLayout ph = new LinearLayout(act);
        ph.setOrientation(LinearLayout.HORIZONTAL);
        ph.setGravity(Gravity.CENTER_VERTICAL);
        ph.addView(sectionTitle("\u8d26\u53f7\u6b4c\u5355", "\u6536\u85cf / \u6211\u559c\u6b22"));
        View phFlex = new View(act);
        ph.addView(phFlex, lp(0, dp(1), 1f));
        TextView refreshBtn = tv("\u5237\u65b0", 12.5f, GREEN, 1);
        refreshBtn.setGravity(Gravity.CENTER);
        refreshBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        refreshBtn.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x1F), 14));
        addClicks(refreshBtn, new Runnable() {
            public void run() { refreshPlaylists(true); }
        });
        ph.addView(refreshBtn);
        root.addView(ph);
        playlistMineStatus = tv("\u767b\u5f55\u540e\u540c\u6b65\u8d26\u53f7\u6b4c\u5355\u4e0e\u300c\u6211\u559c\u6b22\u300d", 12.5f, SUB, 0);
        LinearLayout.LayoutParams pml = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pml.topMargin = dp(10);
        root.addView(playlistMineStatus, pml);
        playlistRows = new LinearLayout(act);
        playlistRows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams prl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prl.topMargin = dp(4);
        root.addView(playlistRows, prl);
        root.addView(space(dp(20)));

        root.addView(sectionTitle("\u6700\u8fd1\u64ad\u653e", "\u672c\u6b21\u4f1a\u8bdd"));
        mineStatus = tv("\u6682\u65e0\u64ad\u653e\u8bb0\u5f55", 12.5f, SUB, 0);
        LinearLayout.LayoutParams msl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msl.topMargin = dp(8);
        root.addView(mineStatus, msl);
        mineList = new LinearLayout(act);
        mineList.setOrientation(LinearLayout.VERTICAL);
        root.addView(mineList, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(space(dp(24)));
        root.addView(sectionTitle("\u5173\u4e8e", ""));
        root.addView(space(dp(8)));
        TextView about = tv("\u8fd9\u662f\u4e00\u4e2a\u4ee5\u9177\u72d7\u6982\u5ff5\u7248\u4e3a\u64ad\u653e\u5185\u6838\u7684 QQ\u97f3\u4e50 HD \u98ce\u683c\u5ba2\u6237\u7aef\u3002\u66f2\u5e93\u641c\u7d22\u4e0e\u6b4c\u8bcd\u6765\u81ea\u9177\u72d7\uff0c\u754c\u9762\u3001\u5bfc\u822a\u3001\u6a2a\u5c4f\u53cc\u680f\u548c\u5168\u5c4f\u64ad\u653e\u9875\u90fd\u662f\u91cd\u65b0\u7ed8\u5236\u7684\u3002", 13f, SUB, 0);
        root.addView(about);
        mineScroll.addView(root);
        minePage.addView(mineScroll, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        contentHost.addView(minePage, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // =============================================================
    //  Theme picker
    // =============================================================
    void buildThemeSwatches() {
        if (themeRow == null) return;
        themeRow.removeAllViews();
        final String cur = readTheme(act);
        for (final String[] t : THEMES) {
            final boolean sel = t[0].equals(cur);
            LinearLayout item = new LinearLayout(act);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(dp(4), dp(4), dp(4), dp(4));
            View dot = new View(act);
            GradientDrawable gd;
            if ("system".equals(t[0])) {
                gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFF4CA1FF, 0xFFFF6B9A, 0xFF31C27C});
            } else {
                gd = new GradientDrawable();
                gd.setColor(themeColor(act, t[0]));
            }
            gd.setShape(GradientDrawable.OVAL);
            gd.setStroke(dp(sel ? 3 : 1), sel ? 0xFFFFFFFF : 0x33FFFFFF);
            dot.setBackground(gd);
            item.addView(dot, lp(dp(38), dp(38)));
            TextView lab = tv(t[1], 11.5f, sel ? GREEN : SUB, sel ? 1 : 0);
            lab.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams ll = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ll.topMargin = dp(6);
            item.addView(lab, ll);
            addClicks(item, new Runnable() {
                public void run() { applyTheme(t[0]); }
            });
            LinearLayout.LayoutParams il = lp(dp(86), ViewGroup.LayoutParams.WRAP_CONTENT);
            il.rightMargin = dp(4);
            themeRow.addView(item, il);
        }
    }

    void applyTheme(String key) {
        if (key == null) return;
        if (key.equals(readTheme(act))) return;
        saveTheme(act, key);
        ViewGroup parent = (ViewGroup) getParent();
        if (parent == null) return;
        int tab = curTab;
        parent.removeView(this);
        try {
            QqHdShell fresh = new QqHdShell(act);
            fresh.selectTab(tab);
            fresh.attachTo(parent);
            Toast.makeText(act, "\u5df2\u5207\u6362\u4e3b\u9898\uff1a" + themeName(key), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Log.w(TAG, "applyTheme fail", t);
        }
    }

    // =============================================================
    //  Account playlists
    // =============================================================
    void buildPlaylistPage() {
        playlistPage = new FrameLayout(act);
        playlistPage.setBackgroundColor(BG);
        playlistPage.setVisibility(View.GONE);
        playlistPage.setClickable(true);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(28), padTop + dp(14), dp(28), dp(12));

        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = tv("\u2039", 34f, TEXT, 1);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(4), 0, dp(16), dp(6));
        addClicks(back, new Runnable() { public void run() { closePlaylist(); } });
        head.addView(back, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout hc = new LinearLayout(act);
        hc.setOrientation(LinearLayout.VERTICAL);
        playlistTitle = tv("\u6b4c\u5355", 23f, TEXT, 1);
        playlistSub = tv("", 12f, SUB, 0);
        LinearLayout.LayoutParams psl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psl.topMargin = dp(3);
        hc.addView(playlistTitle);
        hc.addView(playlistSub, psl);
        head.addView(hc, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(head);
        root.addView(space(dp(8)));

        playlistStatus = tv("", 12.5f, SUB, 0);
        root.addView(playlistStatus);
        playlistScroll = new ScrollView(act);
        playlistScroll.setVerticalScrollBarEnabled(false);
        playlistList = new LinearLayout(act);
        playlistList.setOrientation(LinearLayout.VERTICAL);
        playlistList.setPadding(0, dp(6), 0, dp(20));
        playlistScroll.addView(playlistList);
        LinearLayout.LayoutParams scl = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scl.topMargin = dp(4);
        root.addView(playlistScroll, scl);

        playlistPage.addView(root, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        contentHost.addView(playlistPage, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    void closePlaylist() {
        currentPlaylist = null;
        if (playlistPage != null) playlistPage.setVisibility(View.GONE);
        if (curTab == 2 && minePage != null) {
            minePage.setVisibility(View.VISIBLE);
            animatePageIn(minePage, -1f);
        }
    }

    void refreshPlaylists(boolean force) {
        if (playlistRows == null) return;
        final Account ac = readAccount();
        if (!ac.ok()) {
            playlists.clear();
            playlistsLoaded = false;
            playlistsUid = "";
            playlistRows.removeAllViews();
            playlistMineStatus.setVisibility(View.VISIBLE);
            playlistMineStatus.setText("\u767b\u5f55\u540e\u81ea\u52a8\u540c\u6b65\u8d26\u53f7\u6b4c\u5355\u4e0e\u300c\u6211\u559c\u6b22\u300d");
            return;
        }
        if (!force && ac.uid.equals(playlistsUid) && (playlistsLoaded || playlistsLoading)) {
            if (playlistsLoaded) renderPlaylists();
            return;
        }
        if (playlistsLoading) return;
        playlistsLoading = true;
        playlistsLoaded = false;
        playlistsUid = ac.uid;
        playlists.clear();
        playlistRows.removeAllViews();
        playlistMineStatus.setVisibility(View.VISIBLE);
        playlistMineStatus.setText("\u6b63\u5728\u540c\u6b65\u8d26\u53f7\u6b4c\u5355\u2026");
        new Thread(new Runnable() {
            public void run() {
                final List<Playlist> list = fetchPlaylists(ac, deviceMid(act));
                ui.post(new Runnable() {
                    public void run() {
                        playlistsLoading = false;
                        Account now = readAccount();
                        if (!now.ok() || !now.uid.equals(ac.uid)) {
                            playlistsUid = "";
                            return;
                        }
                        if (list == null) {
                            playlistMineStatus.setVisibility(View.VISIBLE);
                            playlistMineStatus.setText("\u6b4c\u5355\u540c\u6b65\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u7f51\u7edc\u540e\u70b9\u5237\u65b0");
                            return;
                        }
                        playlists.clear();
                        playlists.addAll(list);
                        playlistsLoaded = true;
                        renderPlaylists();
                    }
                });
            }
        }, "kg-playlists").start();
    }

    void renderPlaylists() {
        if (playlistRows == null) return;
        playlistRows.removeAllViews();
        if (playlists.isEmpty()) {
            playlistMineStatus.setVisibility(View.VISIBLE);
            playlistMineStatus.setText("\u8d26\u53f7\u91cc\u8fd8\u6ca1\u6709\u6b4c\u5355\uff0c\u53bb\u9177\u72d7\u6982\u5ff5\u7248\u6536\u85cf\u4e00\u4e9b\u5427");
            return;
        }
        playlistMineStatus.setVisibility(View.GONE);
        for (int i = 0; i < playlists.size(); i++) {
            final Playlist p = playlists.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(8), dp(12), dp(8));
            row.setBackground(ParallelManager.pill(act, 0x00000000, 16));
            CoverView cv = new CoverView(act);
            cv.setRadiusDp(12);
            cv.setCover(p.cover);
            row.addView(cv, lp(dp(54), dp(54)));
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cl = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cl.leftMargin = dp(14);
            cl.rightMargin = dp(10);
            LinearLayout nameRow = new LinearLayout(act);
            nameRow.setOrientation(LinearLayout.HORIZONTAL);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView nm = tv(p.name, 15.5f, TEXT, 1);
            nm.setMaxLines(1);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            nameRow.addView(nm);
            if (p.isDef == 2) {
                TextView tag = tv("\u6211\u559c\u6b22", 10.5f, GREEN, 1);
                tag.setPadding(dp(8), dp(2), dp(8), dp(2));
                tag.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x24), 8));
                LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tl.leftMargin = dp(8);
                nameRow.addView(tag, tl);
            }
            col.addView(nameRow);
            String desc = p.count + " \u9996" + (TextUtils.isEmpty(p.creator) ? "" : "  \u00b7  " + p.creator)
                    + (p.type == 1 ? "  \u00b7  \u6536\u85cf\u7684\u6b4c\u5355" : "");
            TextView sub = tv(desc, 11.5f, SUB, 0);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = dp(3);
            col.addView(sub, sl);
            row.addView(col, cl);
            row.addView(tv("\u203a", 22f, DIM, 0));
            addClicks(row, new Runnable() {
                public void run() { openPlaylist(p); }
            });
            LinearLayout.LayoutParams rlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
            rlp.topMargin = dp(2);
            playlistRows.addView(row, rlp);
        }
    }

    void openPlaylist(final Playlist p) {
        if (p == null) return;
        currentPlaylist = p;
        if (playlistPage == null) buildPlaylistPage();
        if (homePage != null) homePage.setVisibility(View.GONE);
        if (searchPage != null) searchPage.setVisibility(View.GONE);
        if (minePage != null) minePage.setVisibility(View.GONE);
        playlistPage.setVisibility(View.VISIBLE);
        animatePageIn(playlistPage, 1f);
        playlistTitle.setText(p.name);
        playlistSub.setText(p.count + " \u9996" + (p.type == 1 ? "  \u00b7  \u6536\u85cf\u7684\u6b4c\u5355" : "  \u00b7  \u9177\u72d7\u8d26\u53f7"));
        playlistList.removeAllViews();
        playlistScroll.scrollTo(0, 0);
        playlistStatus.setVisibility(View.VISIBLE);
        playlistStatus.setText("\u6b63\u5728\u52a0\u8f7d\u6b4c\u5355\u2026");
        final Account ac = readAccount();
        if (!ac.ok()) {
            playlistStatus.setText("\u8bf7\u5148\u767b\u5f55\u9177\u72d7\u8d26\u53f7");
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                final List<Song> list = fetchPlaylistSongs(p, ac, deviceMid(act));
                ui.post(new Runnable() {
                    public void run() {
                        if (currentPlaylist != p) return;
                        if (list == null) {
                            playlistStatus.setVisibility(View.VISIBLE);
                            playlistStatus.setText("\u6b4c\u5355\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u7f51\u7edc");
                            return;
                        }
                        if (list.isEmpty()) {
                            playlistStatus.setVisibility(View.VISIBLE);
                            playlistStatus.setText("\u6b4c\u5355\u91cc\u8fd8\u6ca1\u6709\u6b4c\u66f2");
                            return;
                        }
                        playlistStatus.setVisibility(View.GONE);
                        playlistSub.setText(list.size() + " \u9996  \u00b7  " + p.name);
                        fillSongList(playlistList, list, true);
                    }
                });
            }
        }, "kg-playlist-songs").start();
    }

    static String encodeQuery(TreeMap<String, String> q) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : q.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            try {
                sb.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8"));
                sb.append('=');
                sb.append(java.net.URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
            } catch (Throwable ignore) { }
        }
        return sb.toString();
    }

    static String rawPairs(TreeMap<String, String> q) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : q.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue() == null ? "" : e.getValue());
        }
        return sb.toString();
    }

    static String httpPostWithHeaders(String url, Map<String, String> headers, byte[] body) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setDoInput(true);
            c.setUseCaches(false);
            c.setRequestProperty("Accept", "*/*");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            c.setFixedLengthStreamingMode(body.length);
            java.io.OutputStream os = c.getOutputStream();
            os.write(body);
            os.flush();
            os.close();
            int code = c.getResponseCode();
            java.io.InputStream in = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            if (in == null) return null;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 2 * 1024 * 1024) break;
            }
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            Log.w(TAG, "post fail " + url, t);
            return null;
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Throwable ignore) { }
            }
        }
    }

    static List<Playlist> fetchPlaylists(Account ac, String mid) {
        if (ac == null || !ac.ok()) return null;
        try {
            long now = System.currentTimeMillis() / 1000L;
            final String body = "{\"userid\":\"" + ac.uid + "\",\"token\":\"" + ac.token
                    + "\",\"total_ver\":0,\"type\":2,\"page\":1,\"pagesize\":50}";
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("appid", KG_APP_ID);
            q.put("clientver", KG_CLIENT_VER);
            q.put("clienttime", String.valueOf(now));
            q.put("dfid", "-");
            q.put("mid", mid);
            q.put("uuid", mid);
            q.put("token", ac.token);
            q.put("userid", ac.uid);
            q.put("plat", "1");
            String sig = md5(KG_SALT + rawPairs(q) + body + KG_SALT);
            q.put("signature", sig);
            String url = "http://gateway.kugou.com/cloudlist.service/v8/get_all_list?" + encodeQuery(q);
            Map<String, String> hd = new java.util.HashMap<String, String>();
            hd.put("User-Agent", KG_UA);
            hd.put("dfid", "-");
            hd.put("mid", mid);
            hd.put("clienttime", String.valueOf(now));
            hd.put("kg-rc", "1");
            hd.put("Content-Type", "application/json");
            String txt = httpPostWithHeaders(url, hd, body.getBytes("UTF-8"));
            if (TextUtils.isEmpty(txt)) {
                Log.w(TAG, "playlists empty response");
                return null;
            }
            JSONObject root = new JSONObject(txt);
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                Log.w(TAG, "playlists status=" + root.optInt("status", 0) + " err=" + root.optString("error_msg", ""));
                return null;
            }
            JSONArray info = data.optJSONArray("info");
            List<Playlist> out = new ArrayList<Playlist>();
            Playlist liked = null;
            if (info != null) {
                for (int i = 0; i < info.length(); i++) {
                    JSONObject o = info.optJSONObject(i);
                    if (o == null) continue;
                    Playlist p = new Playlist();
                    p.gid = o.optString("global_collection_id", "");
                    p.name = o.optString("name", "");
                    p.creator = o.optString("list_create_username", "");
                    p.count = o.optInt("count", o.optInt("m_count", 0));
                    p.listId = o.optInt("listid", o.optInt("list_id", 0));
                    p.isDef = o.optInt("is_def", 0);
                    p.type = o.optInt("type", 0);
                    String pic = o.optString("pic", "");
                    if (!TextUtils.isEmpty(pic)) {
                        p.cover = pic.replace("{size}", "400");
                    }
                    if (TextUtils.isEmpty(p.gid) || TextUtils.isEmpty(p.name)) continue;
                    if (p.isDef == 2) liked = p;
                    else out.add(p);
                }
            }
            List<Playlist> sorted = new ArrayList<Playlist>();
            if (liked != null) sorted.add(liked);
            sorted.addAll(out);
            Log.i(TAG, "playlists " + sorted.size());
            return sorted;
        } catch (Throwable t) {
            Log.w(TAG, "fetchPlaylists fail", t);
            return null;
        }
    }

    static List<Song> fetchPlaylistSongs(Playlist p, Account ac, String mid) {
        if (p == null || ac == null || !ac.ok()) return null;
        List<Song> all = new ArrayList<Song>();
        final int pageSize = 50;
        boolean gotAny = false;
        try {
            for (int page = 0; page < 8; page++) {
                long now = System.currentTimeMillis() / 1000L;
                TreeMap<String, String> q = new TreeMap<String, String>();
                q.put("appid", KG_APP_ID);
                q.put("clientver", KG_CLIENT_VER);
                q.put("clienttime", String.valueOf(now));
                q.put("dfid", "-");
                q.put("mid", mid);
                q.put("uuid", mid);
                q.put("token", ac.token);
                q.put("userid", ac.uid);
                q.put("area_code", "1");
                q.put("begin_idx", String.valueOf(page * pageSize));
                q.put("plat", "1");
                q.put("type", "1");
                q.put("mode", "1");
                q.put("personal_switch", "1");
                q.put("pagesize", String.valueOf(pageSize));
                q.put("global_collection_id", p.gid);
                q.put("module", "CloudMusic");
                q.put("need_sort", "1");
                q.put("need_rd", "0");
                String sig = md5(KG_SALT + rawPairs(q) + KG_SALT);
                q.put("signature", sig);
                String url = "http://gateway.kugou.com/pubsongs/v2/get_other_list_file_nofilt?" + encodeQuery(q);
                Map<String, String> hd = new java.util.HashMap<String, String>();
                hd.put("User-Agent", KG_UA);
                hd.put("dfid", "-");
                hd.put("mid", mid);
                hd.put("clienttime", String.valueOf(now));
                hd.put("kg-rc", "1");
                String txt = httpWithHeaders(url, hd);
                if (TextUtils.isEmpty(txt)) break;
                JSONObject root = new JSONObject(txt);
                JSONObject data = root.optJSONObject("data");
                if (data == null) {
                    Log.w(TAG, "playlist songs status=" + root.optInt("status", 0) + " err=" + root.optString("error_msg", ""));
                    break;
                }
                JSONArray songs = data.optJSONArray("songs");
                if (songs == null || songs.length() == 0) {
                    gotAny = true;
                    break;
                }
                gotAny = true;
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject o = songs.optJSONObject(i);
                    if (o == null) continue;
                    Song s = parsePlaylistSong(o);
                    if (s != null) all.add(s);
                }
                if (songs.length() < pageSize) break;
            }
            Log.i(TAG, "playlist tracks " + p.name + " -> " + all.size());
            return all;
        } catch (Throwable t) {
            Log.w(TAG, "fetchPlaylistSongs fail", t);
            return gotAny ? all : null;
        }
    }

    static Song parsePlaylistSong(JSONObject o) {
        if (o == null) return null;
        try {
            Song s = new Song();
            String h128 = "", h320 = "", hsq = "", hhires = "";
            int sqBitrate = 0, hiresBitrate = 0, hqBitrate = 0, hiresLevel = 0, flacLevel = 0;
            JSONArray rg = o.optJSONArray("relate_goods");
            if (rg != null) {
                for (int i = 0; i < rg.length(); i++) {
                    JSONObject g = rg.optJSONObject(i);
                    if (g == null) continue;
                    String h = g.optString("hash", "");
                    if (TextUtils.isEmpty(h)) continue;
                    int br = g.optInt("bitrate", 0);
                    int lv = g.optInt("level", 0);
                    if (br <= 128 && lv <= 2) {
                        if (TextUtils.isEmpty(h128)) h128 = h;
                    } else if (br <= 320 && lv <= 4) {
                        if (hqBitrate == 0 || br > hqBitrate) { hqBitrate = br; h320 = h; }
                    } else if (lv >= 6 || br >= 1400) {
                        // level 6 / bitrate >= 1400: Hi-Res (or above)
                        if (hiresBitrate == 0 || br >= hiresBitrate) { hiresBitrate = br; hhires = h; hiresLevel = lv; }
                    } else {
                        // level 5 / above 320 but below Hi-Res: lossless FLAC
                        if (sqBitrate == 0 || br >= sqBitrate) { sqBitrate = br; hsq = h; flacLevel = lv; }
                    }
                }
            }
            if (TextUtils.isEmpty(hhires) && hiresLevel == 0) {
                // Some older responses omit level; a very high bitrate hash is Hi-Res.
                for (int i = 0; rg != null && i < rg.length(); i++) {
                    JSONObject g = rg.optJSONObject(i);
                    if (g == null) continue;
                    int br = g.optInt("bitrate", 0);
                    if (br >= 1400) hhires = g.optString("hash", "");
                }
            }
            s.hash = o.optString("hash", "");
            if (TextUtils.isEmpty(s.hash)) s.hash = o.optString("filehash", "");
            if (TextUtils.isEmpty(s.hash)) s.hash = h128;
            if (TextUtils.isEmpty(s.hash)) return null;
            s.hqHash = h320;
            s.sqHash = hsq;
            s.hiresHash = hhires;

            String artist = "";
            JSONArray si = o.optJSONArray("singerinfo");
            if (si != null) {
                StringBuilder ab = new StringBuilder();
                for (int i = 0; i < si.length(); i++) {
                    JSONObject x = si.optJSONObject(i);
                    if (x == null) continue;
                    String n = x.optString("name", "");
                    if (TextUtils.isEmpty(n)) continue;
                    if (ab.length() > 0) ab.append(" / ");
                    ab.append(n);
                }
                artist = ab.toString();
            }
            if (TextUtils.isEmpty(artist)) artist = o.optString("singername", "");
            String title = o.optString("songname", "");
            if (TextUtils.isEmpty(title)) {
                String nm = o.optString("name", "");
                int k = nm.indexOf(" - ");
                if (k > 0) {
                    if (TextUtils.isEmpty(artist)) artist = nm.substring(0, k).trim();
                    title = nm.substring(k + 3).trim();
                } else {
                    title = nm;
                }
            }
            if (TextUtils.isEmpty(title)) title = "\u672a\u77e5\u6b4c\u66f2";
            if (TextUtils.isEmpty(artist)) artist = "\u672a\u77e5\u827a\u4eba";
            s.title = title;
            s.artist = artist;
            String album = o.optString("album_name", "");
            JSONObject alb = o.optJSONObject("albuminfo");
            if (alb != null) {
                String an = alb.optString("name", "");
                if (!TextUtils.isEmpty(an)) album = an;
            }
            s.album = album;
            long dur = o.optLong("timelen", 0);
            if (dur == 0) dur = o.optLong("duration", 0);
            if (dur > 0 && dur < 10000) dur = dur * 1000L;
            s.durationMs = dur;
            s.albumId = o.optLong("album_id", 0);
            long aid = o.optLong("album_audio_id", 0);
            if (aid == 0) aid = o.optLong("mixsongid", 0);
            if (aid == 0) aid = o.optLong("audio_id", 0);
            s.audioId = aid;
            String cover = "";
            JSONObject tp = o.optJSONObject("trans_param");
            if (tp != null) cover = tp.optString("union_cover", "");
            if (TextUtils.isEmpty(cover)) cover = o.optString("cover", "");
            s.cover = cover.replace("{size}", "400");
            return s;
        } catch (Throwable t) {
            Log.w(TAG, "parsePlaylistSong fail", t);
            return null;
        }
    }

    // =============================================================
    //  Playlist write API (收藏 / 添加歌曲 / 新建歌单)
    // =============================================================
    static String gatewaySignedPost(String path, TreeMap<String, String> q, String bodyStr, Account ac, String mid, String xRouter) {
        try {
            if (q != null) {
                q.put("signature", md5(KG_SALT + rawPairs(q) + bodyStr + KG_SALT));
                String url = "https://gateway.kugou.com" + path + "?" + encodeQuery(q);
                Map<String, String> hd = new java.util.HashMap<String, String>();
                hd.put("User-Agent", KG_UA);
                hd.put("dfid", "-");
                hd.put("mid", mid);
                hd.put("clienttime", q.get("clienttime"));
                hd.put("kg-rc", "1");
                hd.put("Content-Type", "application/json");
                if (!TextUtils.isEmpty(xRouter)) hd.put("x-router", xRouter);
                return httpPostWithHeaders(url, hd, bodyStr.getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            Log.w(TAG, "gatewaySignedPost fail " + path, t);
        }
        return null;
    }

    static JSONObject cloudWrite(String path, JSONObject body, Account ac, String mid, boolean withLast) {
        try {
            if (ac == null || !ac.ok()) return null;
            long now = System.currentTimeMillis() / 1000L;
            TreeMap<String, String> q = new TreeMap<String, String>();
            q.put("appid", KG_APP_ID);
            q.put("clientver", KG_CLIENT_VER);
            q.put("clienttime", String.valueOf(now));
            q.put("dfid", "-");
            q.put("mid", mid);
            q.put("uuid", mid);
            q.put("token", ac.token);
            q.put("userid", ac.uid);
            q.put("plat", "1");
            if (withLast) {
                q.put("last_time", String.valueOf(now));
                q.put("last_area", "gztx");
            }
            String txt = gatewaySignedPost(path, q, body.toString(), ac, mid, "");
            if (TextUtils.isEmpty(txt)) return null;
            return new JSONObject(txt);
        } catch (Throwable t) {
            Log.w(TAG, "cloudWrite fail " + path, t);
            return null;
        }
    }

    static JSONObject createPlaylist(String name, boolean priv, Account ac, String mid) {
        try {
            if (ac == null || !ac.ok() || TextUtils.isEmpty(name)) return null;
            JSONObject body = new JSONObject();
            body.put("userid", Long.parseLong(ac.uid));
            body.put("token", ac.token);
            body.put("total_ver", 0);
            body.put("name", name.trim());
            body.put("type", 0);
            body.put("source", 1);
            body.put("is_pri", priv ? 1 : 0);
            body.put("list_create_userid", 0);
            body.put("list_create_listid", 0);
            body.put("list_create_gid", "");
            body.put("from_shupinmv", 0);
            JSONObject root = cloudWrite("/cloudlist.service/v5/add_list", body, ac, mid, true);
            if (root == null) return null;
            JSONObject data = root.optJSONObject("data");
            if (data == null) return null;
            JSONObject info = data.optJSONObject("info");
            return info != null ? info : data;
        } catch (Throwable t) {
            Log.w(TAG, "createPlaylist fail", t);
            return null;
        }
    }

    static JSONObject addSongToPlaylist(Playlist p, Song s, Account ac, String mid) {
        try {
            if (p == null || p.listId <= 0 || s == null || TextUtils.isEmpty(s.hash)) return null;
            JSONObject body = new JSONObject();
            body.put("userid", Long.parseLong(ac.uid));
            body.put("token", ac.token);
            body.put("listid", p.listId);
            body.put("list_ver", 0);
            body.put("type", 0);
            body.put("slow_upload", 1);
            body.put("scene", "false;null");
            JSONArray arr = new JSONArray();
            JSONObject d = new JSONObject();
            d.put("number", 1);
            d.put("name", s.title);
            d.put("hash", s.hash.toLowerCase());
            d.put("size", 0);
            d.put("sort", 0);
            d.put("timelen", s.durationMs > 0 ? s.durationMs / 1000L : 0L);
            d.put("bitrate", 0);
            d.put("album_id", s.albumId);
            d.put("mixsongid", s.audioId);
            arr.put(d);
            body.put("data", arr);
            return cloudWrite("/cloudlist.service/v4/add_song", body, ac, mid, true);
        } catch (Throwable t) {
            Log.w(TAG, "addSongToPlaylist fail", t);
            return null;
        }
    }

    static JSONObject deleteSongFromPlaylist(int listId, long fileId, Account ac, String mid) {
        try {
            JSONObject body = new JSONObject();
            body.put("listid", listId);
            body.put("userid", Long.parseLong(ac.uid));
            body.put("token", ac.token);
            body.put("type", 0);
            body.put("list_ver", 0);
            JSONArray arr = new JSONArray();
            JSONObject d = new JSONObject();
            d.put("fileid", fileId);
            arr.put(d);
            body.put("data", arr);
            return cloudWrite("/cloudlist.service/v4/delete_songs", body, ac, mid, false);
        } catch (Throwable t) {
            Log.w(TAG, "deleteSongFromPlaylist fail", t);
            return null;
        }
    }

    static boolean loadLikedState(Playlist liked, Account ac, String mid, HashSet<String> hashes, HashMap<String, Long> fileIds) {
        if (liked == null || liked.listId <= 0 || ac == null || !ac.ok()) return false;
        try {
            hashes.clear();
            fileIds.clear();
            for (int page = 1; page <= 5; page++) {
                JSONObject body = new JSONObject();
                body.put("listid", liked.listId);
                body.put("userid", Long.parseLong(ac.uid));
                body.put("area_code", 1);
                body.put("show_relate_goods", 0);
                body.put("pagesize", 100);
                body.put("allplatform", 1);
                body.put("show_cover", 1);
                body.put("type", 0);
                body.put("token", ac.token);
                body.put("page", page);
                JSONObject root = cloudWrite("/cloudlist.service/v4/get_list_all_file", body, ac, mid, false);
                if (root == null) break;
                JSONObject data = root.optJSONObject("data");
                if (data == null) break;
                JSONArray info = data.optJSONArray("info");
                if (info == null || info.length() == 0) break;
                for (int i = 0; i < info.length(); i++) {
                    JSONObject o = info.optJSONObject(i);
                    if (o == null) continue;
                    String h = o.optString("hash", "").toLowerCase();
                    long fid = o.optLong("fileid", o.optLong("file_id", 0));
                    if (!TextUtils.isEmpty(h) && fid > 0) {
                        hashes.add(h);
                        fileIds.put(h, fid);
                    }
                }
                if (info.length() < 100) break;
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "loadLikedState fail", t);
            return false;
        }
    }

    Playlist findLikedPlaylist() {
        for (int i = 0; i < playlists.size(); i++) {
            if (playlists.get(i).isDef == 2) return playlists.get(i);
        }
        return null;
    }

    // =============================================================
    //  Lists
    // =============================================================
    void fillSongList(final LinearLayout box, final List<Song> list, boolean withIndex) {
        box.removeAllViews();
        heartViews.clear();
        ensureLikedLoaded(false);
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            final Song s = list.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(7), dp(12), dp(7));
            row.setClickable(true);
            // rounded pressed/selected-like background
            row.setBackground(ParallelManager.pill(act, 0x00000000, 14));
            if (withIndex) {
                TextView no = tv(String.format("%02d", i + 1), 12.5f, DIM, 0);
                no.setGravity(Gravity.CENTER);
                row.addView(no, lp(dp(32), dp(40)));
            }
            CoverView cv = new CoverView(act);
            cv.setRadiusDp(10);
            cv.setCover(s.cover);
            row.addView(cv, lp(dp(50), dp(50)));
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cl = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cl.leftMargin = dp(12);
            cl.rightMargin = dp(12);
            TextView tt = tv(s.title, 14.5f, TEXT, 0);
            tt.setMaxLines(1);
            tt.setEllipsize(TextUtils.TruncateAt.END);
            TextView ar = tv(s.artist + (TextUtils.isEmpty(s.album) ? "" : "  \u00b7  " + s.album), 11.5f, SUB, 0);
            ar.setMaxLines(1);
            ar.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams arl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arl.topMargin = dp(3);
            col.addView(tt);
            col.addView(ar, arl);
            row.addView(col, cl);
            if (s.durationMs > 0) {
                row.addView(tv(fmt((int) s.durationMs), 12f, DIM, 0));
            }
            TextView hv = heartButton(s);
            heartViews.add(hv);
            LinearLayout.LayoutParams hlp = lp(dp(40), dp(40));
            hlp.leftMargin = dp(4);
            row.addView(hv, hlp);
            TextView pv = plusButton(s);
            row.addView(pv, lp(dp(28), dp(40)));
            addClicks(row, new Runnable() {
                public void run() {
                    playSong(s, list, idx);
                }
            });
            LinearLayout.LayoutParams rlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
            rlp.topMargin = dp(2);
            box.addView(row, rlp);
        }
    }

    static String fmt(long ms) {
        if (ms < 0) ms = 0;
        int total = (int) (ms / 1000);
        int m = total / 60, sec = total % 60;
        return String.format("%02d:%02d", m, sec);
    }

    // =============================================================
    //  Tabs & responsive layout
    // =============================================================
    void selectTab(int idx) {
        int prev = curTab;
        boolean animate = attached && prev != idx;
        curTab = idx;
        currentPlaylist = null;
        if (playlistPage != null) playlistPage.setVisibility(View.GONE);
        View target = null;
        if (homePage != null) {
            if (idx == 0) { target = homePage; homePage.setVisibility(View.VISIBLE); }
            else homePage.setVisibility(View.GONE);
        }
        if (searchPage != null) {
            if (idx == 1) { target = searchPage; searchPage.setVisibility(View.VISIBLE); }
            else searchPage.setVisibility(View.GONE);
        }
        if (minePage != null) {
            if (idx == 2) { target = minePage; minePage.setVisibility(View.VISIBLE); }
            else minePage.setVisibility(View.GONE);
        }
        if (animate && target != null) animatePageIn(target, idx > prev ? 1f : -1f);
        for (int i = 0; i < navWindows.size(); i++) {
            boolean on = i == idx;
            navIcons.get(i).setColor(on ? 0xFFFFFFFF : SUB);
            navLabels.get(i).setTextColor(on ? 0xFFFFFFFF : SUB);
            navWindows.get(i).setBackgroundColor(0x00000000);
            if (i < bottomIcons.size()) {
                bottomIcons.get(i).setColor(on ? 0xFFFFFFFF : SUB);
                bottomLabels.get(i).setTextColor(on ? 0xFFFFFFFF : SUB);
                bottomWindows.get(i).setBackgroundColor(0x00000000);
            }
        }
        final int fIdx = idx;
        final boolean fanim = animate;
        ui.post(new Runnable() { public void run() { updateNavIndicator(fIdx, fanim); } });
        if (idx == 2) refreshMine();
    }

    void animatePageIn(View page, float dir) {
        if (page == null) return;
        page.animate().cancel();
        page.setAlpha(0f);
        page.setTranslationX(dir * dp(30));
        page.animate().alpha(1f).translationX(0f)
                .setDuration(230)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
    }

    void updateNavIndicator(int idx, boolean animate) {
        if (sideBox != null && navIndicator != null && idx >= 0 && idx < navWindows.size()) {
            View item = navWindows.get(idx);
            if (sideBox.getWidth() > 0 && item.getHeight() > 0) {
                int h = navIndicator.getHeight();
                if (h <= 0) h = dp(62);
                float ty = item.getTop() + (item.getHeight() - h) / 2f;
                boolean moveAnim = animate && navAnimIdx >= 0 && navAnimIdx != idx;
                navIndicator.setVisibility(View.VISIBLE);
                navIndicator.animate().cancel();
                if (moveAnim) {
                    navIndicator.setScaleX(0.84f);
                    navIndicator.setScaleY(0.92f);
                    navIndicator.animate().translationY(ty).scaleX(1f).scaleY(1f)
                            .setDuration(280)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                            .start();
                } else {
                    navIndicator.setTranslationY(ty);
                    navIndicator.setScaleX(1f);
                    navIndicator.setScaleY(1f);
                }
                navAnimIdx = idx;
            } else {
                ui.postDelayed(new Runnable() {
                    public void run() { updateNavIndicator(idx, false); }
                }, 80);
            }
        }
        if (bottomBox != null && bottomIndicator != null && idx >= 0 && idx < 3) {
            int w = bottomBox.getWidth();
            if (w > 0) {
                int padding = dp(8);
                float step = (w - padding * 2) / 3f;
                int iw = (int) step - dp(14);
                if (iw < dp(40)) iw = dp(40);
                ViewGroup.LayoutParams blp = bottomIndicator.getLayoutParams();
                if (blp.width != iw) {
                    blp.width = iw;
                    blp.height = dp(46);
                    bottomIndicator.setLayoutParams(blp);
                }
                float tx = padding + idx * step + (step - iw) / 2f;
                float ty = (bottomBox.getHeight() - padBottom - dp(46)) / 2f;
                if (ty < 0) ty = 0;
                boolean moveAnim = animate && bottomAnimIdx >= 0 && bottomAnimIdx != idx;
                bottomIndicator.setVisibility(View.VISIBLE);
                bottomIndicator.animate().cancel();
                bottomIndicator.setTranslationY(ty);
                if (moveAnim) {
                    bottomIndicator.setScaleX(0.86f);
                    bottomIndicator.animate().translationX(tx).scaleX(1f)
                            .setDuration(270)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                            .start();
                } else {
                    bottomIndicator.setTranslationX(tx);
                    bottomIndicator.setScaleX(1f);
                }
                bottomAnimIdx = idx;
            }
        }
    }

    void layoutMode(boolean land) {
        landscape = land;
        if (sidebar == null) return;
        if (sideBox != null) sideBox.setVisibility(land ? View.VISIBLE : View.GONE);
        if (bottomBox != null) bottomBox.setVisibility(land ? View.GONE : View.VISIBLE);
        FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) mainWrap.getLayoutParams();
        mlp.leftMargin = land ? dp(92) : 0;
        mlp.bottomMargin = land ? 0 : (dp(62) + padBottom);
        mainWrap.setLayoutParams(mlp);
        FrameLayout.LayoutParams chp = (FrameLayout.LayoutParams) contentHost.getLayoutParams();
        chp.bottomMargin = (miniWrap != null && miniWrap.getVisibility() == View.VISIBLE) ? dp(78) : (land ? dp(6) : dp(2));
        contentHost.setLayoutParams(chp);
        requestLayout();
        ui.post(new Runnable() { public void run() { updateNavIndicator(curTab, false); } });
        if (playerOpen) buildPlayerLayout();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        final boolean land = w > h && !isMulti();
        if (land != landscape || oldw == 0) {
            post(new Runnable() {
                public void run() { layoutMode(land); }
            });
        }
    }

    public boolean onTouchEvent(MotionEvent ev) {
        return true;
    }

    public void attachTo(ViewGroup content) {
        if (content == null) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(this, lp);
        attached = true;
        post(new Runnable() {
            public void run() {
                layoutMode(getWidth() > getHeight() && !isMulti());
                ensureNotifPermission();
            }
        });
    }

    // =============================================================
    //  Home data
    // =============================================================
    void loadHome() {
        if (loadedHome) return;
        loadedHome = true;
        new Thread(new Runnable() {
            public void run() {
                final List<Song> list = searchSongs("\u70ed\u95e8", 14);
                ui.post(new Runnable() {
                    public void run() {
                        homeSongs.clear();
                        homeSongs.addAll(list);
                        homeStatus.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
                        if (list.isEmpty()) homeStatus.setText("\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u7f51\u7edc");
                        fillSongList(homeList, list, true);
                    }
                });
            }
        }, "kg-home").start();
    }

    void openLogin() {
        try {
            Intent it = new Intent();
            it.setClassName(act, "com.kugou.common.useraccount.app.KgUserLoginAndRegActivity");
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            act.startActivity(it);
        } catch (Throwable t) {
            try {
                Intent it = new Intent();
                it.setClassName(act, "com.kugou.common.useraccount.QuickLoginActivity");
                act.startActivity(it);
            } catch (Throwable t2) {
                Toast.makeText(act, "\u65e0\u6cd5\u6253\u5f00\u767b\u5f55\u754c\u9762", Toast.LENGTH_SHORT).show();
            }
        }
    }

    void refreshAccountUi() {
        if (meName == null) return;
        final Account ac = readAccount();
        if (ac.ok()) {
            meName.setText("\u9177\u72d7\u7528\u6237  " + ac.uid);
            meLoginLabel.setText("\u5207\u6362\u8d26\u53f7 / \u91cd\u65b0\u767b\u5f55");
            meLoginBtn.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x1F), 16));
            meLoginLabel.setTextColor(GREEN);
            final VipInfo cached = getVipCached(act, ac.uid);
            if (cached != null) {
                if (cached.active) {
                    meDesc.setText("\u5df2\u767b\u5f55 \u00b7 " + cached.label
                            + (TextUtils.isEmpty(cached.expire) ? "" : " \u00b7 " + cached.expire + " \u5230\u671f"));
                    meDesc.setTextColor(0xFFF4D58A);
                } else {
                    meDesc.setText("\u5df2\u767b\u5f55 \u00b7 \u666e\u901a\u7528\u6237\uff08\u672a\u5f00\u901a VIP\uff09");
                    meDesc.setTextColor(0xCCFFFFFF);
                }
            } else {
                meDesc.setText("\u5df2\u767b\u5f55 \u00b7 \u6b63\u5728\u83b7\u53d6\u4f1a\u5458\u72b6\u6001\u2026");
                meDesc.setTextColor(0xCCFFFFFF);
                if (!vipFetching) {
                    vipFetching = true;
                    new Thread(new Runnable() {
                        public void run() {
                            final VipInfo vi = fetchVip(ac, deviceMid(act));
                            if (vi != null) saveVipCache(act, ac.uid, vi);
                            ui.post(new Runnable() {
                                public void run() {
                                    vipFetching = false;
                                    Account now = readAccount();
                                    if (now.ok() && now.uid.equals(ac.uid)) {
                                        if (vi == null && meDesc != null) {
                                            meDesc.setText("\u5df2\u767b\u5f55 \u00b7 \u4f1a\u5458\u72b6\u6001\u83b7\u53d6\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u7f51\u7edc");
                                            meDesc.setTextColor(0xCCFFFFFF);
                                        }
                                        refreshAccountUi();
                                    }
                                }
                            });
                        }
                    }, "kg-vip").start();
                }
            }
        } else {
            meName.setText("\u672a\u767b\u5f55");
            meDesc.setText("\u767b\u5f55\u540e\u53ef\u64ad\u653e\u4f1a\u5458\u6b4c\u66f2\u3001\u4f7f\u7528\u9ad8\u54c1 320K / \u65e0\u635f FLAC");
            meDesc.setTextColor(0xCCFFFFFF);
            meLoginLabel.setText("\u767b\u5f55\u9177\u72d7\u8d26\u53f7");
            meLoginBtn.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x33), 16));
            meLoginLabel.setTextColor(TEXT);
        }
        updateQualityUi();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == View.VISIBLE) {
            post(new Runnable() {
                public void run() {
                    if (curTab == 2) refreshMine();
                }
            });
        }
    }

    void refreshMine() {
        if (mineList == null) return;
        refreshAccountUi();
        refreshPlaylists(false);
        if (recentSongs.isEmpty()) {
            mineStatus.setVisibility(View.VISIBLE);
            mineStatus.setText("\u6682\u65e0\u64ad\u653e\u8bb0\u5f55");
            mineList.removeAllViews();
        } else {
            mineStatus.setVisibility(View.GONE);
            fillSongList(mineList, recentSongs, false);
        }
    }

    // =============================================================
    //  Playback engine (delegates to QqHdPlayerService + MediaSession)
    // =============================================================
    void ensureNotifPermission() {
        if (notifAsked) return;
        notifAsked = true;
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                act.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7712);
            }
        } catch (Throwable ignore) { }
    }

    void playSong(Song s, List<Song> from, int index) {
        playSongAt(s, from, index, 0);
    }

    void playSongAt(final Song s, final List<Song> from, final int index, final long startPosMs) {
        if (s == null) return;
        current = s;
        queue.clear();
        if (from != null) queue.addAll(from);
        if (queue.isEmpty()) queue.add(s);
        queueIndex = index >= 0 && index < queue.size() ? index : -1;
        if (queueIndex < 0) {
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i) == s) { queueIndex = i; break; }
            }
        }
        preparing = true;
        playing = false;
        positionMs = Math.max(0, startPosMs);
        positionAt = SystemClock.elapsedRealtime();
        durationMs = s.durationMs;
        recentSongs.remove(s);
        recentSongs.add(0, s);
        while (recentSongs.size() > 20) recentSongs.remove(recentSongs.size() - 1);
        updateMini();
        showMini(true);
        if (playerOpen) updateFullMeta();
        if (curTab == 2) refreshMine();
        startTick();
        QqHdPlayerService.requestPlay(act, s, new ArrayList<Song>(queue), queueIndex, Math.max(0, startPosMs));
    }

    void syncStateFromService() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc == null) return;
        if (svc.current == null) {
            if (current != null || !queue.isEmpty()) {
                current = null;
                queue.clear();
                queueIndex = -1;
                playing = false;
                preparing = false;
                durationMs = 0;
                positionMs = 0;
                if (miniWrap != null) showMini(false);
                if (playerOpen) closePlayer();
                updatePlayIcon();
                if (fullModeBtn != null) fullModeBtn.setText(playModeLabel(readPlayMode(act)));
                if (fullQueueBtn != null) fullQueueBtn.setText(playQueueCountLabel());
            }
            return;
        }
        boolean changed = false;
        if (svc.current != null) {
            changed = svc.current != current;
            current = svc.current;
            queue.clear();
            queue.addAll(svc.queue);
            queueIndex = svc.queueIndex;
            if (changed) {
                recentSongs.remove(current);
                recentSongs.add(0, current);
                while (recentSongs.size() > 20) recentSongs.remove(recentSongs.size() - 1);
                showMini(true);
            }
        }
        preparing = svc.preparing;
        playing = svc.playing;
        if (svc.durationMs > 0) durationMs = svc.durationMs;
        else if (current != null) durationMs = current.durationMs;
        updateMini();
        updatePlayIcon();
        if (playerOpen) {
            if (changed) {
                updateFullMeta();
                requestLyric();
            }
            updateFullProgress();
            updateQualityChip();
        }
        if (changed && curTab == 2) refreshMine();
        if (fullModeBtn != null) fullModeBtn.setText(playModeLabel(readPlayMode(act)));
        if (fullQueueBtn != null) fullQueueBtn.setText(playQueueCountLabel());
    }

    void togglePlay() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc == null) {
            if (current != null) playSongAt(current, new ArrayList<Song>(queue), queueIndex, positionMs);
            return;
        }
        svc.toggleInternal();
        syncStateFromService();
    }

    void pause() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null) {
            svc.pauseInternal(true);
            syncStateFromService();
            return;
        }
        playing = false;
        updateMini();
        updatePlayIcon();
    }

    void resume() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null) {
            svc.resumeInternal();
            syncStateFromService();
            return;
        }
        if (current != null) playSongAt(current, new ArrayList<Song>(queue), queueIndex, positionMs);
    }

    void nextSong() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && !svc.queue.isEmpty()) {
            svc.nextInternal();
            return;
        }
        if (queue.isEmpty()) {
            if (recentSongs.size() > 1) {
                playSong(recentSongs.get(1), new ArrayList<Song>(recentSongs), 1);
            }
            return;
        }
        int ni = queueIndex + 1;
        if (ni < 0 || ni >= queue.size()) ni = 0;
        playSong(queue.get(ni), new ArrayList<Song>(queue), ni);
    }

    void prevSong() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && !svc.queue.isEmpty()) {
            svc.prevInternal();
            return;
        }
        if (queue.isEmpty()) return;
        int pi = queueIndex - 1;
        if (pi < 0) pi = queue.size() - 1;
        playSong(queue.get(pi), new ArrayList<Song>(queue), pi);
    }

    long currentPos() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && svc.current == current) return svc.currentPos();
        return positionMs;
    }

    long totalDur() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && svc.current == current && svc.durationMs > 0) return svc.durationMs;
        return durationMs;
    }

    void seekTo(long ms) {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && svc.current == current) {
            svc.seekInternal(ms);
            return;
        }
        positionMs = ms;
        positionAt = SystemClock.elapsedRealtime();
    }

    // =============================================================
    //  Quality selection
    // =============================================================
    void styleQualityBtn(LinearLayout btn, TextView tx, boolean selected, boolean available) {
        if (btn == null || tx == null) return;
        if (selected) {
            btn.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x33), 18));
            tx.setTextColor(GREEN);
        } else {
            btn.setBackground(ParallelManager.pill(act, available ? CARD2 : 0xFF171A20, 18));
            tx.setTextColor(available ? TEXT : DIM);
        }
    }

    void updateQualityUi() {
        Account ac = readAccount();
        VipInfo vi = ac.ok() ? getVipCached(act, ac.uid) : null;
        String cur = readQuality(act);
        boolean vip = ac.ok() && vi != null && vi.active;
        if (!ac.ok()) cur = Q_128;
        else if ((Q_FLAC.equals(cur) || Q_HIRES.equals(cur)) && vi != null && !vi.active) cur = Q_320;
        styleQualityBtn(qual128Btn, qual128T, Q_128.equals(cur), true);
        styleQualityBtn(qual320Btn, qual320T, Q_320.equals(cur), ac.ok());
        styleQualityBtn(qualFlacBtn, qualFlacT, Q_FLAC.equals(cur), vip);
        styleQualityBtn(qualHiresBtn, qualHiresT, Q_HIRES.equals(cur), vip);
        if (qualHint != null) {
            if (!ac.ok()) qualHint.setText("当前：标准 128K · 登录后可用高品 320K、无损 FLAC 与 Hi-Res");
            else if (vi == null) qualHint.setText("当前：" + qualityLabel(cur) + " · 正在获取会员状态…");
            else if (!vi.active) qualHint.setText("当前：" + qualityLabel(cur) + " · 普通用户（无损与 Hi-Res 需豪华 VIP）");
            else qualHint.setText("当前：" + qualityLabel(cur) + " · " + vi.label + " 已激活，Hi-Res 按歌曲支持自动回退");
        }
        updateQualityChip();
    }

    void updateQualityChip() {
        if (fullQualityChip == null) return;
        QqHdPlayerService svc = QqHdPlayerService.inst;
        String q = svc != null && svc.current == current ? svc.currentQuality : "";
        if (TextUtils.isEmpty(q)) q = readQuality(act);
        fullQualityChip.setText(qualityShort(q));
    }

    void setQuality(final String q) {
        final Account ac = readAccount();
        if (Q_320.equals(q) && !ac.ok()) {
            Toast.makeText(act, "请先到「我的」登录酷狗账号，登录后才能使用高品 320K", Toast.LENGTH_LONG).show();
            return;
        }
        if (Q_FLAC.equals(q) || Q_HIRES.equals(q)) {
            if (!ac.ok()) {
                Toast.makeText(act, "请先到「我的」登录酷狗账号，无损/ Hi-Res 需豪华 VIP", Toast.LENGTH_LONG).show();
                return;
            }
            VipInfo vi = getVipCached(act, ac.uid);
            if (vi == null) {
                Toast.makeText(act, "正在确认会员状态…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    public void run() {
                        final VipInfo f = fetchVip(ac, deviceMid(act));
                        if (f != null) saveVipCache(act, ac.uid, f);
                        ui.post(new Runnable() {
                            public void run() {
                                if (f == null) {
                                    Toast.makeText(act, "无法获取会员状态，请检查网络", Toast.LENGTH_LONG).show();
                                    return;
                                }
                                if (!f.active) {
                                    Toast.makeText(act, "当前账号未开通豪华 VIP，无损与 Hi-Res 仅限 VIP 使用", Toast.LENGTH_LONG).show();
                                    updateQualityUi();
                                    refreshAccountUi();
                                    return;
                                }
                                setQuality(q);
                            }
                        });
                    }
                }, "kg-vip").start();
                return;
            }
            if (!vi.active) {
                Toast.makeText(act, "当前账号未开通豪华 VIP，无损与 Hi-Res 仅限 VIP 使用", Toast.LENGTH_LONG).show();
                updateQualityUi();
                return;
            }
        }
        saveQuality(act, q);
        updateQualityUi();
        Toast.makeText(act, "播放音质已切换为 " + qualityLabel(q), Toast.LENGTH_SHORT).show();
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null && svc.playing && current != null) {
            long pos = svc.currentPos();
            playSongAt(current, new ArrayList<Song>(queue), queueIndex, pos);
        }
    }

    void cycleQuality() {
        String cur = readQuality(act);
        String next = Q_320;
        if (Q_128.equals(cur)) next = Q_320;
        else if (Q_320.equals(cur)) next = Q_FLAC;
        else if (Q_FLAC.equals(cur)) next = Q_HIRES;
        else next = Q_128;
        setQuality(next);
    }

    void glassPill(TextView v, boolean active) {
        if (v == null) return;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{active ? withAlpha(GREEN, 0x55) : 0x33FFFFFF,
                        active ? withAlpha(GREEN, 0x28) : 0x16FFFFFF});
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), active ? withAlpha(GREEN, 0xAA) : 0x3DFFFFFF);
        v.setBackground(g);
    }

    GradientDrawable glassCircleBg(boolean accent) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{accent ? 0x88FFFFFF : 0x52FFFFFF,
                        accent ? withAlpha(GREEN, 0x88) : 0x1FFFFFFF,
                        accent ? withAlpha(GREEN, 0x55) : 0x14FFFFFF});
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(dp(1), accent ? 0xAAFFFFFF : 0x66FFFFFF);
        return g;
    }

    FrameLayout glassIconButton(IconView icon, int boxDp, int iconDp, boolean accent) {
        FrameLayout wrap = new FrameLayout(act);
        wrap.setBackground(glassCircleBg(accent));
        wrap.setElevation(dp(3));
        wrap.addView(icon, flp(dp(iconDp), dp(iconDp), Gravity.CENTER));
        return wrap;
    }

    void updateStatusLyricButtons() {
        boolean on = readStatusLyric(act);
        boolean locked = readStatusLyricLock(act);
        if (stLyricToggle != null) {
            stLyricToggle.setText(on ? "\u6b4c\u8bcd\u5f00\u542f" : "\u6b4c\u8bcd\u5173\u95ed");
            glassPill(stLyricToggle, on);
        }
        if (stLyricLock != null) glassPill(stLyricLock, locked);
        if (stLyricUnlock != null) glassPill(stLyricUnlock, !locked);
    }

    String playQueueCountLabel() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        int n = svc != null ? svc.queue.size() : queue.size();
        return "\u961f\u5217 " + n;
    }

    void cyclePlayMode() {
        String cur = readPlayMode(act);
        String next = MODE_SHUFFLE;
        if (MODE_ORDER.equals(cur)) next = MODE_SHUFFLE;
        else if (MODE_SHUFFLE.equals(cur)) next = MODE_SINGLE;
        else next = MODE_ORDER;
        savePlayMode(act, next);
        if (fullModeBtn != null) fullModeBtn.setText(playModeLabel(next));
        Toast.makeText(act, "\u64ad\u653e\u6a21\u5f0f\uff1a" + playModeLabel(next), Toast.LENGTH_SHORT).show();
    }

    boolean isLiked(Song s) {
        if (s == null || TextUtils.isEmpty(s.hash)) return false;
        synchronized (likedHashes) {
            return likedHashes.contains(s.hash.toLowerCase());
        }
    }

    void updateHeartView(TextView hv, boolean liked) {
        if (hv == null) return;
        hv.setText(liked ? "\u2665" : "\u2661");
        hv.setTextColor(liked ? 0xFFFF5C8A : 0x99FFFFFF);
    }

    void refreshHeartViews() {
        for (TextView hv : heartViews) {
            Object tag = hv.getTag();
            if (tag instanceof String) {
                boolean liked;
                synchronized (likedHashes) {
                    liked = likedHashes.contains(((String) tag).toLowerCase());
                }
                updateHeartView(hv, liked);
            }
        }
        updateFullActions();
    }

    void ensureLikedLoaded(final boolean force) {
        final Account ac = readAccount();
        if (!ac.ok()) {
            likedLoaded = false;
            return;
        }
        if (!force && ac.uid.equals(likedUid) && (likedLoaded || likedLoading)) return;
        if (likedLoading) return;
        likedLoading = true;
        likedUid = ac.uid;
        new Thread(new Runnable() {
            public void run() {
                Account a2 = readAccount();
                String mid = readMid();
                Playlist liked = findLikedPlaylist();
                if (liked == null) {
                    List<Playlist> fresh = fetchPlaylists(a2, mid);
                    for (Playlist p : fresh) {
                        if (p.isDef == 2) { liked = p; break; }
                    }
                }
                if (liked == null) {
                    liked = new Playlist();
                    liked.listId = 2;
                    liked.isDef = 2;
                }
                final boolean ok = loadLikedState(liked, a2, mid, likedHashes, likedFileIds);
                ui.post(new Runnable() {
                    public void run() {
                        likedLoading = false;
                        likedLoaded = ok;
                        if (ok) refreshHeartViews();
                    }
                });
            }
        }, "kg-liked-load").start();
    }

    long extractFileId(JSONObject root) {
        try {
            if (root == null) return 0;
            JSONObject data = root.optJSONObject("data");
            Object info = data != null ? data.opt("info") : null;
            if (info instanceof JSONArray) {
                JSONObject o = ((JSONArray) info).optJSONObject(0);
                if (o != null) return o.optLong("fileid", o.optLong("file_id", 0));
            } else if (info instanceof JSONObject) {
                JSONObject o = (JSONObject) info;
                long v = o.optLong("fileid", o.optLong("file_id", 0));
                if (v <= 0 && o.optJSONArray("info") != null) {
                    JSONObject o2 = o.optJSONArray("info").optJSONObject(0);
                    if (o2 != null) v = o2.optLong("fileid", o2.optLong("file_id", 0));
                }
                return v;
            }
        } catch (Throwable ignore) { }
        return 0;
    }

    static boolean writeOk(JSONObject root) {
        if (root == null) return false;
        if (root.optInt("status", 0) == 1) return true;
        if (root.optInt("error_code", -1) == 0) return true;
        return root.optInt("errcode", -1) == 0 && root.has("data");
    }

    void toggleFavorite(final Song s, final TextView hv) {
        final Account ac = readAccount();
        if (!ac.ok()) {
            Toast.makeText(act, "\u8bf7\u5148\u767b\u5f55", Toast.LENGTH_SHORT).show();
            return;
        }
        if (s == null || TextUtils.isEmpty(s.hash)) {
            Toast.makeText(act, "\u7f3a\u5c11\u6b4c\u66f2\u4fe1\u606f", Toast.LENGTH_SHORT).show();
            return;
        }
        final String h = s.hash.toLowerCase();
        new Thread(new Runnable() {
            public void run() {
                Account a2 = readAccount();
                String mid = readMid();
                Playlist liked = findLikedPlaylist();
                if (liked == null) {
                    List<Playlist> fresh = fetchPlaylists(a2, mid);
                    for (Playlist p : fresh) {
                        if (p.isDef == 2) { liked = p; break; }
                    }
                }
                if (liked == null) {
                    liked = new Playlist();
                    liked.listId = 2;
                    liked.isDef = 2;
                }
                if (!likedLoaded || !likedUid.equals(a2.uid)) {
                    loadLikedState(liked, a2, mid, likedHashes, likedFileIds);
                    likedUid = a2.uid;
                    likedLoaded = true;
                }
                boolean was;
                synchronized (likedHashes) {
                    was = likedHashes.contains(h);
                }
                boolean ok = false;
                String msg;
                if (was) {
                    Long fid;
                    synchronized (likedHashes) {
                        fid = likedFileIds.get(h);
                    }
                    if (fid == null) {
                        loadLikedState(liked, a2, mid, likedHashes, likedFileIds);
                        synchronized (likedHashes) {
                            fid = likedFileIds.get(h);
                        }
                    }
                    if (fid != null) {
                        JSONObject r = deleteSongFromPlaylist(liked.listId, fid, a2, mid);
                        ok = writeOk(r);
                    }
                    if (ok) {
                        synchronized (likedHashes) {
                            likedHashes.remove(h);
                            likedFileIds.remove(h);
                        }
                        msg = "\u5df2\u53d6\u6d88\u6536\u85cf";
                    } else {
                        msg = "\u53d6\u6d88\u6536\u85cf\u5931\u8d25";
                    }
                } else {
                    JSONObject r = addSongToPlaylist(liked, s, a2, mid);
                    ok = writeOk(r);
                    if (ok) {
                        long fid = extractFileId(r);
                        synchronized (likedHashes) {
                            likedHashes.add(h);
                            if (fid > 0) likedFileIds.put(h, fid);
                        }
                        msg = "\u5df2\u6536\u85cf\u5230\u6211\u559c\u6b22\u7684";
                    } else {
                        msg = "\u6536\u85cf\u5931\u8d25";
                    }
                }
                final String fmsg = msg;
                ui.post(new Runnable() {
                    public void run() {
                        Toast.makeText(act, fmsg, Toast.LENGTH_SHORT).show();
                        refreshHeartViews();
                        if (hv != null) updateHeartView(hv, isLiked(s));
                    }
                });
            }
        }, "kg-fav").start();
    }

    TextView heartButton(final Song s) {
        final TextView hv = tv(isLiked(s) ? "\u2665" : "\u2661", 21f, 0x99FFFFFF, 0);
        hv.setGravity(Gravity.CENTER);
        hv.setIncludeFontPadding(false);
        hv.setPadding(dp(4), dp(2), dp(4), dp(2));
        if (s != null && !TextUtils.isEmpty(s.hash)) hv.setTag(s.hash.toLowerCase());
        updateHeartView(hv, isLiked(s));
        addClicks(hv, new Runnable() { public void run() { toggleFavorite(s, hv); } });
        return hv;
    }

    TextView plusButton(final Song s) {
        TextView pv = tv("\uff0b", 17f, 0xCCFFFFFF, 1);
        pv.setGravity(Gravity.CENTER);
        pv.setPadding(dp(8), dp(4), dp(8), dp(4));
        addClicks(pv, new Runnable() { public void run() { showAddToPlaylistDialog(s); } });
        return pv;
    }

    void showAddToPlaylistDialog(final Song s) {
        final Account ac = readAccount();
        if (!ac.ok()) {
            Toast.makeText(act, "\u8bf7\u5148\u767b\u5f55", Toast.LENGTH_SHORT).show();
            return;
        }
        if (s == null || TextUtils.isEmpty(s.hash)) return;
        if (playlists.isEmpty()) {
            Toast.makeText(act, "\u6b63\u5728\u83b7\u53d6\u6b4c\u5355\u2026", Toast.LENGTH_SHORT).show();
            new Thread(new Runnable() {
                public void run() {
                    Account a2 = readAccount();
                    final List<Playlist> list = fetchPlaylists(a2, readMid());
                    ui.post(new Runnable() {
                        public void run() {
                            if (list.isEmpty()) {
                                Toast.makeText(act, "\u6ca1\u6709\u53ef\u7528\u6b4c\u5355", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            synchronized (playlists) {
                                playlists.clear();
                                playlists.addAll(list);
                            }
                            showAddToPlaylistDialog(s);
                        }
                    });
                }
            }, "kg-pl-fetch").start();
            return;
        }
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(24), dp(18), dp(24), dp(16));
        panel.setClickable(true);
        TextView title = tv("\u6dfb\u52a0\u5230\u6b4c\u5355", 17f, TEXT, 1);
        panel.addView(title);
        TextView sub = tv(s.title + " - " + s.artist, 12f, SUB, 0);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4); slp.bottomMargin = dp(10);
        panel.addView(sub, slp);
        ScrollView sc = new ScrollView(act);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        // 新建歌单入口
        LinearLayout newRow = new LinearLayout(act);
        newRow.setOrientation(LinearLayout.HORIZONTAL);
        newRow.setGravity(Gravity.CENTER_VERTICAL);
        newRow.setBackground(ParallelManager.pill(act, 0x26FFFFFF, 12));
        newRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView newIcon = tv("\uff0b", 18f, GREEN, 1);
        newRow.addView(newIcon, lp(dp(30), dp(30)));
        TextView newTxt = tv("\u65b0\u5efa\u6b4c\u5355\u5e76\u6dfb\u52a0", 14f, GREEN, 1);
        LinearLayout.LayoutParams nlp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = dp(8);
        newRow.addView(newTxt, nlp);
        addClicks(newRow, new Runnable() {
            public void run() {
                dlg.dismiss();
                showCreatePlaylistDialog(s);
            }
        });
        LinearLayout.LayoutParams nrlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        nrlp.bottomMargin = dp(6);
        list.addView(newRow, nrlp);
        ArrayList<Playlist> snapshot;
        synchronized (playlists) {
            snapshot = new ArrayList<Playlist>(playlists);
        }
        for (int i = 0; i < snapshot.size(); i++) {
            final Playlist p = snapshot.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            row.setBackground(ParallelManager.pill(act, 0x12FFFFFF, 12));
            TextView name = tv(p.name, 14f, TEXT, 0);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView cnt = tv(p.count > 0 ? p.count + "\u9996" : "", 11.5f, DIM, 0);
            row.addView(cnt);
            addClicks(row, new Runnable() {
                public void run() {
                    dlg.dismiss();
                    addSongToPlaylistAsync(p, s);
                }
            });
            LinearLayout.LayoutParams rlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
            rlp.bottomMargin = dp(6);
            list.addView(row, rlp);
        }
        sc.addView(list);
        int rows = snapshot.size() + 1;
        int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.56f);
        panel.addView(sc, lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxH, dp(58) * rows + dp(8))));
        FrameLayout.LayoutParams plp = flp(dp(460), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        dim.addView(panel, plp);
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
    }

    void addSongToPlaylistAsync(final Playlist p, final Song s) {
        Toast.makeText(act, "\u6b63\u5728\u6dfb\u52a0\u5230\u300c" + p.name + "\u300d\u2026", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                Account a2 = readAccount();
                JSONObject r = addSongToPlaylist(p, s, a2, readMid());
                final boolean ok = writeOk(r);
                ui.post(new Runnable() {
                    public void run() {
                        Toast.makeText(act, ok ? "\u5df2\u6dfb\u52a0\u5230\u300c" + p.name + "\u300d" : "\u6dfb\u52a0\u5931\u8d25\uff0c\u8bf7\u7a0d\u540e\u91cd\u8bd5", Toast.LENGTH_SHORT).show();
                        if (ok && curTab == 2) refreshMine();
                    }
                });
            }
        }, "kg-add-song").start();
    }

    void showCreatePlaylistDialog(final Song addAfter) {
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(24), dp(20), dp(24), dp(16));
        panel.setClickable(true);
        TextView title = tv("\u65b0\u5efa\u6b4c\u5355", 17f, TEXT, 1);
        panel.addView(title);
        final EditText et = new EditText(act);
        et.setHint("\u8f93\u5165\u6b4c\u5355\u540d\u79f0");
        et.setHintTextColor(0x66FFFFFF);
        et.setTextColor(0xFFFFFFFF);
        et.setTextSize(15f);
        et.setSingleLine(true);
        et.setPadding(dp(14), dp(10), dp(14), dp(10));
        et.setBackground(ParallelManager.pill(act, 0x22FFFFFF, 12));
        LinearLayout.LayoutParams elp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        elp.topMargin = dp(14); elp.bottomMargin = dp(14);
        panel.addView(et, elp);
        final boolean[] priv = new boolean[]{false};
        final TextView privBtn = tv("\u79c1\u5bc6\u6b4c\u5355\uff1a\u5426", 12.5f, 0xCCFFFFFF, 0);
        privBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        glassPill(privBtn, false);
        addClicks(privBtn, new Runnable() {
            public void run() {
                priv[0] = !priv[0];
                privBtn.setText("\u79c1\u5bc6\u6b4c\u5355\uff1a" + (priv[0] ? "\u662f" : "\u5426"));
            }
        });
        panel.addView(privBtn, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout btns = new LinearLayout(act);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.RIGHT);
        TextView cancel = tv("\u53d6\u6d88", 13.5f, 0xCCFFFFFF, 1);
        cancel.setPadding(dp(18), dp(10), dp(18), dp(10));
        glassPill(cancel, false);
        addClicks(cancel, new Runnable() { public void run() { dlg.dismiss(); } });
        TextView ok = tv("\u521b\u5efa", 13.5f, 0xFFFFFFFF, 1);
        ok.setPadding(dp(22), dp(10), dp(22), dp(10));
        GradientDrawable og = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(GREEN, 0xDD), withAlpha(GREEN, 0x88)});
        og.setCornerRadius(dp(16));
        og.setStroke(dp(1), withAlpha(GREEN, 0xFF));
        ok.setBackground(og);
        LinearLayout.LayoutParams olp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = dp(12);
        btns.addView(cancel);
        btns.addView(ok, olp);
        LinearLayout.LayoutParams blp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(18);
        panel.addView(btns, blp);
        addClicks(ok, new Runnable() {
            public void run() {
                final String name = et.getText().toString().trim();
                if (TextUtils.isEmpty(name)) {
                    Toast.makeText(act, "\u8bf7\u8f93\u5165\u6b4c\u5355\u540d\u79f0", Toast.LENGTH_SHORT).show();
                    return;
                }
                dlg.dismiss();
                createPlaylistAsync(name, priv[0], addAfter);
            }
        });
        FrameLayout.LayoutParams plp = flp(dp(460), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        dim.addView(panel, plp);
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
        try {
            et.requestFocus();
            if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        } catch (Throwable ignore) { }
    }

    void createPlaylistAsync(final String name, final boolean priv, final Song addAfter) {
        Toast.makeText(act, "\u6b63\u5728\u521b\u5efa\u2026", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                Account a2 = readAccount();
                String mid = readMid();
                JSONObject info = createPlaylist(name, priv, a2, mid);
                if (info == null) {
                    ui.post(new Runnable() { public void run() {
                        Toast.makeText(act, "\u521b\u5efa\u6b4c\u5355\u5931\u8d25", Toast.LENGTH_SHORT).show();
                    }});
                    return;
                }
                final Playlist np = new Playlist();
                np.name = info.optString("name", name);
                np.listId = (int) info.optLong("listid", info.optLong("list_id", 0));
                np.count = 0;
                boolean added = false;
                if (addAfter != null && np.listId > 0) {
                    JSONObject r = addSongToPlaylist(np, addAfter, a2, mid);
                    added = writeOk(r);
                }
                final boolean fadded = added;
                ui.post(new Runnable() {
                    public void run() {
                        Toast.makeText(act, fadded ? "\u5df2\u521b\u5efa\u5e76\u6dfb\u52a0\u5230\u300c" + np.name + "\u300d" : "\u5df2\u521b\u5efa\u300c" + np.name + "\u300d", Toast.LENGTH_SHORT).show();
                        new Thread(new Runnable() {
                            public void run() {
                                Account a3 = readAccount();
                                final List<Playlist> fresh = fetchPlaylists(a3, readMid());
                                ui.post(new Runnable() {
                                    public void run() {
                                        if (!fresh.isEmpty()) {
                                            synchronized (playlists) {
                                                playlists.clear();
                                                playlists.addAll(fresh);
                                            }
                                        }
                                        if (curTab == 2) refreshMine();
                                        else if (currentPlaylist != null) openPlaylist(currentPlaylist);
                                    }
                                });
                            }
                        }, "kg-pl-refresh").start();
                    }
                });
            }
        }, "kg-pl-create").start();
    }

    void showQueueDialog() {
        final QqHdPlayerService svc = QqHdPlayerService.inst;
        final ArrayList<Song> q = new ArrayList<Song>();
        int curIdx = -1;
        if (svc != null && !svc.queue.isEmpty()) {
            q.addAll(svc.queue);
            curIdx = svc.queueIndex;
        } else {
            q.addAll(queue);
            curIdx = queueIndex;
        }
        if (q.isEmpty()) {
            Toast.makeText(act, "\u6682\u65e0\u64ad\u653e\u961f\u5217", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(24), dp(18), dp(24), dp(16));
        panel.setClickable(true);
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("\u64ad\u653e\u961f\u5217 \u00b7 " + q.size() + " \u9996", 17f, TEXT, 1);
        head.addView(title, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = tv("\u5b8c\u6210", 13f, GREEN, 1);
        close.setPadding(dp(12), dp(6), dp(4), dp(6));
        addClicks(close, new Runnable() { public void run() { dlg.dismiss(); } });
        head.addView(close);
        panel.addView(head);
        panel.addView(space(dp(10)));
        ScrollView sc = new ScrollView(act);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < q.size(); i++) {
            final int idx = i;
            final Song s = q.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(8), dp(10), dp(8));
            boolean cur = i == curIdx;
            if (cur) row.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x26), 12));
            TextView no = tv(String.format("%02d", i + 1), 11.5f, cur ? GREEN : DIM, 1);
            no.setGravity(Gravity.CENTER);
            row.addView(no, lp(dp(32), dp(30)));
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tt = tv(s.title, 13.5f, cur ? GREEN : TEXT, cur ? 1 : 0);
            tt.setMaxLines(1);
            tt.setEllipsize(TextUtils.TruncateAt.END);
            TextView ar = tv(s.artist, 11f, SUB, 0);
            ar.setMaxLines(1);
            ar.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(tt);
            col.addView(ar);
            LinearLayout.LayoutParams cl = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cl.leftMargin = dp(10);
            row.addView(col, cl);
            if (cur) {
                TextView playing = tv("\u64ad\u653e\u4e2d", 10.5f, GREEN, 1);
                playing.setPadding(dp(8), dp(3), dp(8), dp(3));
                playing.setBackground(ParallelManager.pill(act, withAlpha(GREEN, 0x24), 8));
                row.addView(playing);
            }
            TextView del = tv("\u00d7", 19f, 0x99FFFFFF, 0);
            del.setGravity(Gravity.CENTER);
            del.setPadding(dp(6), 0, dp(6), 0);
            addClicks(del, new Runnable() {
                public void run() {
                    dlg.dismiss();
                    removeQueueItem(idx);
                    ui.post(new Runnable() { public void run() { showQueueDialog(); } });
                }
            });
            LinearLayout.LayoutParams dlp = lp(dp(34), dp(36));
            dlp.leftMargin = dp(8);
            row.addView(del, dlp);
            addClicks(row, new Runnable() {
                public void run() {
                    if (svc != null) svc.jumpInternal(idx);
                    else playSong(q.get(idx), q, idx);
                    dlg.dismiss();
                }
            });
            LinearLayout.LayoutParams rlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
            rlp.topMargin = dp(2);
            list.addView(row, rlp);
        }
        sc.addView(list);
        panel.addView(sc, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams plp = flp(dp(560), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        dim.addView(panel, plp);
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            try {
                int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.72f);
                sc.getLayoutParams().height = Math.min(maxH, dp(58) * q.size() + dp(20));
                panel.requestLayout();
            } catch (Throwable ignore) { }
        }
    }

    void removeQueueItem(int idx) {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null) {
            svc.removeFromQueue(idx);
            syncStateFromService();
        } else {
            if (idx < 0 || idx >= queue.size()) return;
            boolean was = idx == queueIndex;
            queue.remove(idx);
            if (queueIndex > idx) queueIndex--;
            if (queue.isEmpty()) {
                queueIndex = -1;
                current = null;
                playing = false;
                preparing = false;
                showMini(false);
                closePlayer();
            } else if (was) {
                if (queueIndex >= queue.size()) queueIndex = 0;
                if (queueIndex < 0) queueIndex = 0;
                playSong(queue.get(queueIndex), new ArrayList<Song>(queue), queueIndex);
            }
        }
        if (queue.isEmpty() && current == null) {
            if (miniWrap != null) showMini(false);
            if (fullQueueBtn != null) fullQueueBtn.setText(playQueueCountLabel());
        } else {
            updateMini();
            if (fullQueueBtn != null) fullQueueBtn.setText(playQueueCountLabel());
        }
        Toast.makeText(act, "\u5df2\u4ece\u64ad\u653e\u961f\u5217\u79fb\u9664", Toast.LENGTH_SHORT).show();
    }

    // =============================================================
    //  Mini bar
    // =============================================================
    void showMini(boolean show) {
        miniWrap.setVisibility(show ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams chp = (FrameLayout.LayoutParams) contentHost.getLayoutParams();
        chp.bottomMargin = show ? dp(78) : (landscape ? dp(6) : dp(2));
        contentHost.setLayoutParams(chp);
    }

    void updateMini() {
        if (miniTitle == null) return;
        Song s = current;
        if (s == null) return;
        miniTitle.setText(s.title);
        miniArtist.setText(s.artist);
        miniCover.setCover(s.cover);
        miniPlay.setIcon(playing ? IC_PAUSE : IC_PLAY);
        long dur = totalDur();
        long pos = currentPos();
        miniProgress.setMax(1000);
        miniProgress.setProgress(dur > 0 ? (int) (pos * 1000 / dur) : 0);
        if (miniQueueBtn != null) miniQueueBtn.setText(playQueueCountLabel());
    }

    void updatePlayIcon() {
        if (miniPlay != null) miniPlay.setIcon(playing ? IC_PAUSE : IC_PLAY);
        if (fullPlay != null) fullPlay.setIcon(playing ? IC_PAUSE : IC_PLAY);
        if (danmakuView != null) danmakuView.setRunning(playing && current != null && playerOpen);
    }

    void updateDanmakuButton() {
        if (fullDanmakuBtn != null) glassPill(fullDanmakuBtn, readStatusLyric(act));
    }

    void syncDesktopLyricService() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc != null) {
            svc.syncDesktopLyric();
            svc.updateNotification();
        }
    }

    void applyDanmakuEnabled(boolean on) {
        saveStatusLyric(act, on);
        updateDanmakuButton();
        syncDesktopLyricService();
    }

    void applyDanmakuColor(int color) {
        danmakuColor = color;
        saveDanmakuColor(act, color);
        syncDesktopLyricService();
    }

    void requestOverlayPermission() {
        try {
            Intent it = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.getPackageName()));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(it);
        } catch (Throwable t) {
            Toast.makeText(act, "\u8bf7\u5728\u7cfb\u7edf\u8bbe\u7f6e\u4e2d\u5f00\u542f\u300c\u663e\u793a\u5728\u5176\u4ed6\u5e94\u7528\u7684\u4e0a\u5c42\u300d", Toast.LENGTH_LONG).show();
        }
    }

    boolean hasOverlayPermission() {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(act);
        } catch (Throwable t) {
            return false;
        }
    }

    void showDesktopLyricDialog() {
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(26), dp(20), dp(26), dp(18));
        panel.setClickable(true);
        panel.addView(tv("\u684c\u9762\u6b4c\u8bcd", 18f, TEXT, 1));
        TextView desc = tv("\u64ad\u653e\u65f6\u6b4c\u8bcd\u4ee5\u60ac\u6d6e\u5f39\u5e55\u9501\u5b9a\u5728\u684c\u9762 / \u5176\u4ed6\u5e94\u7528\u4e4b\u4e0a\uff1b\u53d6\u6d88\u9501\u5b9a\u540e\u53ef\u62d6\u52a8\u4f4d\u7f6e\uff0c\u53cc\u51fb\u6d6e\u52a8\u6b4c\u8bcd\u53ef\u5feb\u901f\u8c03\u8272\u3002", 13f, SUB, 0);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(10); dlp.bottomMargin = dp(12);
        panel.addView(desc, dlp);

        // overlay permission warning / grant button
        if (!hasOverlayPermission()) {
            LinearLayout permRow = new LinearLayout(act);
            permRow.setOrientation(LinearLayout.HORIZONTAL);
            permRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView pmsg = tv("\u5c1a\u672a\u6388\u4e88\u300c\u663e\u793a\u5728\u5176\u4ed6\u5e94\u7528\u7684\u4e0a\u5c42\u300d\u6743\u9650", 12.5f, 0xFFFFB0B0, 0);
            permRow.addView(pmsg, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView grant = tv("\u53bb\u6388\u6743", 12.5f, 0xFFFFFFFF, 1);
            grant.setPadding(dp(16), dp(8), dp(16), dp(8));
            GradientDrawable gg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(GREEN, 0xDD), withAlpha(GREEN, 0x88)});
            gg.setCornerRadius(dp(14));
            grant.setBackground(gg);
            addClicks(grant, new Runnable() {
                public void run() {
                    dlg.dismiss();
                    requestOverlayPermission();
                }
            });
            permRow.addView(grant);
            LinearLayout.LayoutParams prlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            prlp.bottomMargin = dp(12);
            panel.addView(permRow, prlp);
        }

        final boolean curOn = readStatusLyric(act);
        final boolean curLock = readStatusLyricLock(act);
        LinearLayout trow = new LinearLayout(act);
        trow.setOrientation(LinearLayout.HORIZONTAL);
        trow.setGravity(Gravity.CENTER_VERTICAL);
        trow.addView(tv("\u6b4c\u8bcd\u5f00\u5173", 13f, 0xCCFFFFFF, 1), lp(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView onBtn = tv("\u6b4c\u8bcd\u5f00\u542f", 13f, 0xFFFFFFFF, 1);
        onBtn.setGravity(Gravity.CENTER);
        onBtn.setPadding(dp(18), dp(8), dp(18), dp(8));
        glassPill(onBtn, curOn);
        final TextView offBtn = tv("\u6b4c\u8bcd\u5173\u95ed", 13f, 0xFFFFFFFF, 1);
        offBtn.setGravity(Gravity.CENTER);
        offBtn.setPadding(dp(18), dp(8), dp(18), dp(8));
        glassPill(offBtn, !curOn);
        addClicks(onBtn, new Runnable() {
            public void run() {
                if (!hasOverlayPermission()) {
                    dlg.dismiss();
                    requestOverlayPermission();
                    return;
                }
                applyDanmakuEnabled(true);
                glassPill(onBtn, true);
                glassPill(offBtn, false);
            }
        });
        addClicks(offBtn, new Runnable() {
            public void run() {
                applyDanmakuEnabled(false);
                glassPill(onBtn, false);
                glassPill(offBtn, true);
            }
        });
        trow.addView(onBtn);
        LinearLayout.LayoutParams oglp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oglp.leftMargin = dp(10);
        trow.addView(offBtn, oglp);
        panel.addView(trow);
        panel.addView(space(dp(10)));

        LinearLayout lrow = new LinearLayout(act);
        lrow.setOrientation(LinearLayout.HORIZONTAL);
        lrow.setGravity(Gravity.CENTER_VERTICAL);
        lrow.addView(tv("\u684c\u9762\u9501\u5b9a", 13f, 0xCCFFFFFF, 1), lp(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView lockBtn = tv("\u9501\u5b9a", 13f, 0xFFFFFFFF, 1);
        lockBtn.setGravity(Gravity.CENTER);
        lockBtn.setPadding(dp(22), dp(8), dp(22), dp(8));
        glassPill(lockBtn, curLock);
        final TextView unlockBtn = tv("\u89e3\u9501", 13f, 0xFFFFFFFF, 1);
        unlockBtn.setGravity(Gravity.CENTER);
        unlockBtn.setPadding(dp(22), dp(8), dp(22), dp(8));
        glassPill(unlockBtn, !curLock);
        addClicks(lockBtn, new Runnable() {
            public void run() {
                saveStatusLyricLock(act, true);
                glassPill(lockBtn, true);
                glassPill(unlockBtn, false);
                syncDesktopLyricService();
                updateStatusLyricButtons();
            }
        });
        addClicks(unlockBtn, new Runnable() {
            public void run() {
                saveStatusLyricLock(act, false);
                glassPill(lockBtn, false);
                glassPill(unlockBtn, true);
                syncDesktopLyricService();
                updateStatusLyricButtons();
            }
        });
        lrow.addView(lockBtn);
        LinearLayout.LayoutParams ulp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.leftMargin = dp(10);
        lrow.addView(unlockBtn, ulp);
        panel.addView(lrow);
        panel.addView(space(dp(14)));

        panel.addView(tv("\u6b4c\u8bcd\u989c\u8272\uff08\u70b9\u51fb\u5373\u65f6\u751f\u6548\uff09", 13f, 0xCCFFFFFF, 1));
        final int[] palette = new int[]{
                0xFFFFFFFF, 0xFFFF6B9A, 0xFFFF5A5A, 0xFFFFA24C, 0xFFFFE066,
                0xFF7CF0C0, 0xFF5CE1E6, 0xFF6EA8FF, 0xFFB68CFF, withAlpha(lyricCursorColor(), 0xFF)
        };
        final int curColor = readDanmakuColor(act);
        final int[] selected = new int[]{curColor};
        final TextView preview = tv("\u684c\u9762\u6b4c\u8bcd\u9884\u89c8\uff1a\u8fd9\u9996\u6b4c\u771f\u597d\u542c", 15f, curColor, 1);
        preview.setGravity(Gravity.CENTER);
        preview.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        preview.setPadding(dp(14), dp(12), dp(14), dp(12));
        preview.setBackground(ParallelManager.pill(act, 0x33000000, 14));
        LinearLayout.LayoutParams plp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(10); plp.bottomMargin = dp(8);
        panel.addView(preview, plp);

        final TextView[] swatches = new TextView[palette.length];
        LinearLayout crow = new LinearLayout(act);
        crow.setOrientation(LinearLayout.HORIZONTAL);
        crow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < palette.length; i++) {
            final int idx = i;
            final TextView dot = tv("", 13f, 0xFFFFFFFF, 1);
            dot.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams swlp = lp(dp(40), dp(40));
            swlp.rightMargin = dp(10);
            crow.addView(dot, swlp);
            swatches[i] = dot;
        }
        for (int i = 0; i < palette.length; i++) {
            final int idx = i;
            final TextView dot = swatches[i];
            addClicks(dot, new Runnable() {
                public void run() {
                    selected[0] = palette[idx];
                    applyDanmakuColor(palette[idx]);
                    preview.setTextColor(palette[idx]);
                    for (int k = 0; k < swatches.length; k++) {
                        GradientDrawable g2 = new GradientDrawable();
                        g2.setShape(GradientDrawable.OVAL);
                        g2.setColor(palette[k]);
                        boolean sel = palette[k] == selected[0];
                        g2.setStroke(dp(sel ? 3 : 1), sel ? 0xFFFFFFFF : 0x55FFFFFF);
                        swatches[k].setBackground(g2);
                        swatches[k].setText(sel ? "\u2713" : "");
                    }
                }
            });
            GradientDrawable g2 = new GradientDrawable();
            g2.setShape(GradientDrawable.OVAL);
            g2.setColor(palette[i]);
            boolean sel = palette[i] == selected[0];
            g2.setStroke(dp(sel ? 3 : 1), sel ? 0xFFFFFFFF : 0x55FFFFFF);
            dot.setBackground(g2);
            dot.setText(sel ? "\u2713" : "");
            dot.setTextColor(palette[i] == 0xFFFFFFFF ? 0xFF101216 : 0xFFFFFFFF);
        }
        panel.addView(crow);
        panel.addView(space(dp(12)));

        LinearLayout btns = new LinearLayout(act);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.RIGHT);
        TextView done = tv("\u5b8c\u6210", 13.5f, 0xFFFFFFFF, 1);
        done.setPadding(dp(24), dp(10), dp(24), dp(10));
        GradientDrawable og = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(GREEN, 0xDD), withAlpha(GREEN, 0x88)});
        og.setCornerRadius(dp(16));
        og.setStroke(dp(1), withAlpha(GREEN, 0xFF));
        done.setBackground(og);
        addClicks(done, new Runnable() { public void run() { dlg.dismiss(); } });
        btns.addView(done);
        panel.addView(btns, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dim.addView(panel, flp(dp(660), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
    }

    void showDanmakuDialog() {
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(26), dp(20), dp(26), dp(18));
        panel.setClickable(true);
        panel.addView(tv("\u6b4c\u8bcd\u5f39\u5e55", 18f, TEXT, 1));
        TextView desc = tv("\u70ed\u95e8\u8bc4\u8bba\u4ee5\u5f39\u5e55\u98d8\u8fc7\u6b4c\u8bcd\u533a\uff1b\u53cc\u51fb\u4efb\u610f\u5f39\u5e55\u4e5f\u53ef\u5feb\u901f\u6253\u5f00\u6b64\u8bbe\u7f6e\u3002", 13f, SUB, 0);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(10); dlp.bottomMargin = dp(14);
        panel.addView(desc, dlp);

        final TextView[] toggleViews = new TextView[2];
        LinearLayout trow = new LinearLayout(act);
        trow.setOrientation(LinearLayout.HORIZONTAL);
        trow.setGravity(Gravity.CENTER_VERTICAL);
        TextView tlabel = tv("\u5f39\u5e55\u5f00\u5173", 13f, 0xCCFFFFFF, 1);
        trow.addView(tlabel, lp(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT));
        final boolean curOn = readDanmakuEnabled(act);
        final TextView onBtn = tv("\u5f39\u5e55\u5f00\u542f", 13f, 0xFFFFFFFF, 1);
        onBtn.setGravity(Gravity.CENTER);
        onBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        glassPill(onBtn, curOn);
        final TextView offBtn = tv("\u5f39\u5e55\u5173\u95ed", 13f, 0xFFFFFFFF, 1);
        offBtn.setGravity(Gravity.CENTER);
        offBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        glassPill(offBtn, !curOn);
        toggleViews[0] = onBtn; toggleViews[1] = offBtn;
        addClicks(onBtn, new Runnable() {
            public void run() {
                applyDanmakuEnabled(true);
                glassPill(onBtn, true);
                glassPill(offBtn, false);
            }
        });
        addClicks(offBtn, new Runnable() {
            public void run() {
                applyDanmakuEnabled(false);
                glassPill(onBtn, false);
                glassPill(offBtn, true);
            }
        });
        trow.addView(onBtn);
        LinearLayout.LayoutParams oglp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oglp.leftMargin = dp(10);
        trow.addView(offBtn, oglp);
        panel.addView(trow);
        LinearLayout.LayoutParams tlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(14);
        panel.addView(space(dp(12)), tlp);

        TextView clabel = tv("\u5f39\u5e55\u989c\u8272\uff08\u70b9\u51fb\u5373\u65f6\u751f\u6548\uff09", 13f, 0xCCFFFFFF, 1);
        panel.addView(clabel);
        final int[] palette = new int[]{
                0xFFFFFFFF, 0xFFFF6B9A, 0xFFFF5A5A, 0xFFFFA24C, 0xFFFFE066,
                0xFF7CF0C0, 0xFF5CE1E6, 0xFF6EA8FF, 0xFFB68CFF, withAlpha(lyricCursorColor(), 0xFF)
        };
        String[] names = new String[]{"\u7eaf\u767d", "\u6a31\u7c89", "\u70ed\u7ea2", "\u6a44\u7eff", "\u6696\u9ec4",
                "\u83e0\u8377\u7eff", "\u51b0\u6676\u9752", "\u661f\u8fb0\u84dd", "\u66ae\u5149\u7d2b", "\u4e3b\u9898\u5bf9\u6bd4\u8272"};
        final TextView[] swatches = new TextView[palette.length];
        final TextView[][] allSwatches = new TextView[1][];
        final TextView preview = tv("\u5f39\u5e55\u9884\u89c8\uff1a\u8fd9\u9996\u6b4c\u771f\u597d\u542c", 14.5f, danmakuColor, 1);
        preview.setGravity(Gravity.CENTER);
        preview.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        preview.setPadding(dp(14), dp(10), dp(14), dp(10));
        preview.setBackground(ParallelManager.pill(act, 0x22FFFFFF, 14));
        LinearLayout.LayoutParams plp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8); plp.bottomMargin = dp(10);
        panel.addView(preview, plp);

        LinearLayout rows = new LinearLayout(act);
        rows.setOrientation(LinearLayout.VERTICAL);
        final int[] selected = new int[]{danmakuColor};
        for (int r = 0; r < 2; r++) {
            LinearLayout crow = new LinearLayout(act);
            crow.setOrientation(LinearLayout.HORIZONTAL);
            crow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams crlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            crlp.bottomMargin = dp(8);
            for (int j = 0; j < 5; j++) {
                final int idx = r * 5 + j;
                final TextView dot = tv("", 12f, 0xFF101216, 1);
                dot.setGravity(Gravity.CENTER);
                dot.setPadding(0, 0, 0, 0);
                LinearLayout.LayoutParams swlp = lp(dp(40), dp(40));
                swlp.rightMargin = dp(12);
                final TextView label = tv(names[idx], 11f, SUB, 0);
                LinearLayout cell = new LinearLayout(act);
                cell.setOrientation(LinearLayout.HORIZONTAL);
                cell.setGravity(Gravity.CENTER_VERTICAL);
                cell.addView(dot, lp(dp(34), dp(34)));
                LinearLayout.LayoutParams lblp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lblp.leftMargin = dp(6);
                cell.addView(label, lblp);
                LinearLayout.LayoutParams cllp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                crow.addView(cell, cllp);
                swatches[idx] = dot;
                addClicks(dot, new Runnable() {
                    public void run() {
                        selected[0] = palette[idx];
                        applyDanmakuColor(palette[idx]);
                        preview.setTextColor(palette[idx]);
                        for (int k = 0; k < swatches.length; k++) {
                            GradientDrawable g2 = new GradientDrawable();
                            g2.setShape(GradientDrawable.OVAL);
                            g2.setColor(palette[k]);
                            boolean sel = palette[k] == selected[0];
                            g2.setStroke(dp(sel ? 3 : 1), sel ? 0xFFFFFFFF : 0x44FFFFFF);
                            swatches[k].setBackground(g2);
                            swatches[k].setText(sel ? "\u2713" : "");
                        }
                    }
                });
                // initialize swatch style
                GradientDrawable g2 = new GradientDrawable();
                g2.setShape(GradientDrawable.OVAL);
                g2.setColor(palette[idx]);
                boolean sel = palette[idx] == selected[0];
                g2.setStroke(dp(sel ? 3 : 1), sel ? 0xFFFFFFFF : 0x44FFFFFF);
                dot.setBackground(g2);
                dot.setText(sel ? "\u2713" : "");
                dot.setTextColor(palette[idx] == 0xFFFFFFFF ? 0xFF101216 : 0xFFFFFFFF);
            }
            rows.addView(crow, crlp);
        }
        panel.addView(rows);

        LinearLayout btns = new LinearLayout(act);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.RIGHT);
        TextView done = tv("\u5b8c\u6210", 13.5f, 0xFFFFFFFF, 1);
        done.setPadding(dp(24), dp(10), dp(24), dp(10));
        GradientDrawable og = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(GREEN, 0xDD), withAlpha(GREEN, 0x88)});
        og.setCornerRadius(dp(16));
        og.setStroke(dp(1), withAlpha(GREEN, 0xFF));
        done.setBackground(og);
        addClicks(done, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout.LayoutParams btlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btlp.topMargin = dp(10);
        btns.addView(done);
        panel.addView(btns, btlp);

        dim.addView(panel, flp(dp(600), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
    }

    // =============================================================
    //  Full player overlay
    // =============================================================
    void buildPlayerOverlay() {
        playerOverlay = new FrameLayout(act);
        playerOverlay.setVisibility(View.GONE);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ParallelManager.blend(GREEN, 0xFF11161B, 0.34f),
                        ParallelManager.blend(GREEN, 0xFF0B1014, 0.12f),
                        BG});
        playerOverlay.setBackground(g);
        playerOverlay.setClickable(true);
        addView(playerOverlay, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    void openPlayer() {
        if (current == null) return;
        playerOpen = true;
        playerOverlay.setVisibility(View.VISIBLE);
        buildPlayerLayout();
        updateFullMeta();
        updateFullProgress();
        requestLyric();
    }

    void closePlayer() {
        playerOpen = false;
        cancelLyricInteraction();
        if (danmakuView != null) danmakuView.setRunning(false);
        playerOverlay.setVisibility(View.GONE);
    }

    void buildPlayerLayout() {
        if (playerOverlay == null) return;
        String orient = landscape ? "land" : "port";
        if (orient.equals(fullOrientation) && playerOverlay.getChildCount() > 0) return;
        fullOrientation = orient;
        cancelLyricInteraction();
        playerOverlay.removeAllViews();
        lyricRows.clear();
        lyricScroll = null;
        lyricList = null;
        lyricWrap = null;
        lyricDash = null;
        lyricCursorTime = null;
        lyricSeekChip = null;
        danmakuView = null;
        fullDanmakuBtn = null;

        // top bar
        FrameLayout top = new FrameLayout(act);
        IconView back = new IconView(act, IC_BACK);
        back.setColor(TEXT);
        back.setPadding(dp(8), dp(8), dp(8), dp(8));
        FrameLayout.LayoutParams blp = flp(dp(44), dp(44), Gravity.START | Gravity.CENTER_VERTICAL);
        top.addView(back, blp);
        addClicks(back, new Runnable() { public void run() { closePlayer(); } });
        TextView tt = tv("\u6b63\u5728\u64ad\u653e", 15f, 0xCCFFFFFF, 0);
        tt.setGravity(Gravity.CENTER);
        top.addView(tt, flp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        LinearLayout topActs = new LinearLayout(act);
        topActs.setOrientation(LinearLayout.HORIZONTAL);
        topActs.setGravity(Gravity.CENTER_VERTICAL);
        fullHeart = tv(isLiked(current) ? "\u2665" : "\u2661", 20f, isLiked(current) ? 0xFFFF5C8A : 0xCCFFFFFF, 0);
        fullHeart.setGravity(Gravity.CENTER);
        fullHeart.setPadding(dp(8), dp(4), dp(8), dp(4));
        updateHeartView(fullHeart, isLiked(current));
        addClicks(fullHeart, new Runnable() { public void run() { toggleFavorite(current, fullHeart); } });
        topActs.addView(fullHeart, lp(dp(40), dp(40)));
        fullAddBtn = tv("\uff0b", 19f, 0xCCFFFFFF, 1);
        fullAddBtn.setGravity(Gravity.CENTER);
        fullAddBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        addClicks(fullAddBtn, new Runnable() { public void run() { showAddToPlaylistDialog(current); } });
        topActs.addView(fullAddBtn, lp(dp(40), dp(40)));
        fullTogetherBtn = tv(TextUtils.isEmpty(togetherGid) ? "\u4e00\u8d77\u542c" : "\u4e00\u8d77\u542c\u4e2d", 11.5f, 0xCCFFFFFF, 1);
        fullTogetherBtn.setGravity(Gravity.CENTER);
        fullTogetherBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        glassPill(fullTogetherBtn, !TextUtils.isEmpty(togetherGid));
        addClicks(fullTogetherBtn, new Runnable() { public void run() { showTogetherDialog(); } });
        LinearLayout.LayoutParams tglp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tglp.leftMargin = dp(4); tglp.rightMargin = dp(8);
        topActs.addView(fullTogetherBtn, tglp);
        fullDanmakuBtn = tv("\u8bcd", 12.5f, 0xE6FFFFFF, 1);
        fullDanmakuBtn.setGravity(Gravity.CENTER);
        fullDanmakuBtn.setPadding(dp(12), dp(5), dp(12), dp(5));
        glassPill(fullDanmakuBtn, readStatusLyric(act));
        addClicks(fullDanmakuBtn, new Runnable() { public void run() { showDesktopLyricDialog(); } });
        LinearLayout.LayoutParams dmlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dmlp.rightMargin = dp(6);
        topActs.addView(fullDanmakuBtn, dmlp);
        fullQualityChip = tv(qualityShort(readQuality(act)), 11.5f, 0xCCFFFFFF, 1);
        fullQualityChip.setGravity(Gravity.CENTER);
        fullQualityChip.setPadding(dp(12), dp(5), dp(12), dp(5));
        bg(fullQualityChip, 0x22FFFFFF, 13);
        addClicks(fullQualityChip, new Runnable() { public void run() { cycleQuality(); } });
        topActs.addView(fullQualityChip, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams qlp = flp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        qlp.rightMargin = dp(18);
        top.addView(topActs, qlp);
        FrameLayout.LayoutParams toplp = flp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        toplp.topMargin = padTop;
        toplp.leftMargin = dp(24); toplp.rightMargin = dp(24);
        playerOverlay.addView(top, toplp);

        // lyric scroll
        lyricWrap = new FrameLayout(act);
        int cursorColor = lyricCursorColor();

        lyricDash = new DashLineView(act);
        lyricDash.setColor(cursorColor);
        lyricDash.setVisibility(View.GONE);
        FrameLayout.LayoutParams dlp = fmargins(flp(ViewGroup.LayoutParams.MATCH_PARENT, dp(8), Gravity.CENTER_VERTICAL),
                dp(28), 0, dp(74), 0);
        lyricWrap.addView(lyricDash, dlp);

        lyricCursorTime = tv("00:00", 12.5f, cursorColor, 1);
        lyricCursorTime.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        lyricCursorTime.setVisibility(View.GONE);
        FrameLayout.LayoutParams ctlp = fmargins(flp(dp(64), dp(28), Gravity.END | Gravity.CENTER_VERTICAL),
                0, 0, dp(8), 0);
        lyricWrap.addView(lyricCursorTime, ctlp);

        lyricScroll = new ScrollView(act);
        lyricScroll.setVerticalScrollBarEnabled(false);
        lyricScroll.setBackgroundColor(0x00000000);
        lyricList = new LinearLayout(act);
        lyricList.setOrientation(LinearLayout.VERTICAL);
        lyricList.setGravity(Gravity.CENTER_HORIZONTAL);
        lyricList.setBackgroundColor(0x00000000);
        int lyPad = dp(260);
        lyricList.setPadding(dp(56), lyPad, dp(56), lyPad);
        lyricScroll.addView(lyricList);
        lyricWrap.addView(lyricScroll, flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        danmakuColor = readDanmakuColor(act);
        danmakuView = null;
        lyricSeekChip = tv("\u53cc\u51fb\u4ece\u8be5\u5904\u542c", 13.5f, 0xFFFFFFFF, 1);
        lyricSeekChip.setGravity(Gravity.CENTER);
        lyricSeekChip.setPadding(dp(20), dp(9), dp(20), dp(9));
        GradientDrawable cig = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x66FFFFFF, 0x33FFFFFF, 0x55FFFFFF});
        cig.setCornerRadius(dp(22));
        cig.setStroke(dp(1), 0xB3FFFFFF);
        lyricSeekChip.setBackground(cig);
        lyricSeekChip.setElevation(dp(8));
        lyricSeekChip.setVisibility(View.GONE);
        FrameLayout.LayoutParams chlp = flp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        chlp.bottomMargin = dp(6);
        lyricWrap.addView(lyricSeekChip, chlp);
        addClicks(lyricSeekChip, new Runnable() { public void run() { chooseLyricFromSelection(); } });

        lyricGesture = new GestureDetector(act, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDown(MotionEvent e) { return true; }
            public boolean onDoubleTap(MotionEvent e) {
                chooseLyricFromSelection();
                return true;
            }
        });
        lyricScroll.setOnTouchListener(new OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) {
                int a = ev.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    cancelLyricAnim();
                    cancelLyricReturnTimer();
                    lyricDragging = true;
                    lyricMoved = false;
                    lyricFree = true;
                    showLyricCursor();
                    updateLyricCursorSelection();
                    if (lyricGesture != null) lyricGesture.onTouchEvent(ev);
                    return false;
                }
                if (lyricGesture != null) lyricGesture.onTouchEvent(ev);
                if (a == MotionEvent.ACTION_MOVE) {
                    if (lyricDragging) {
                        lyricFree = true;
                        lyricMoved = true;
                        updateLyricCursorSelection();
                    }
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    lyricDragging = false;
                    if (lyricFree) {
                        updateLyricCursorSelection();
                        scheduleLyricReturn();
                    }
                }
                return false;
            }
        });
        if (Build.VERSION.SDK_INT >= 23) {
            lyricScroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
                public void onScrollChange(View v, int sx, int sy, int osx, int osy) {
                    if (lyricReturning) return;
                    if (lyricFree) updateLyricCursorSelection();
                }
            });
        }

        fullLyricStatus = tv("\u6b63\u5728\u52a0\u8f7d\u6b4c\u8bcd\u2026", 15f, SUB, 0);
        fullLyricStatus.setGravity(Gravity.CENTER);
        lyricList.addView(fullLyricStatus, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));

        if (landscape) {
            LinearLayout body = new LinearLayout(act);
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left = new LinearLayout(act);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setGravity(Gravity.CENTER_HORIZONTAL);
            fullCover = new CoverView(act);
            fullCover.setRadiusDp(22);
            int cs = Math.min(dp(360), Math.max(dp(240), (int) (getHeight() * 0.48f)));
            left.addView(fullCover, lp(cs, cs));
            fullTitle = tv("", 23f, TEXT, 1);
            fullTitle.setGravity(Gravity.CENTER);
            fullTitle.setMaxLines(1);
            fullTitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams ftl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ftl.topMargin = dp(18); ftl.leftMargin = dp(8); ftl.rightMargin = dp(8);
            left.addView(fullTitle, ftl);
            fullArtist = tv("", 14f, 0xCCFFFFFF, 0);
            fullArtist.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fal = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fal.topMargin = dp(6);
            left.addView(fullArtist, fal);
            fullAlbum = tv("", 12f, 0x88FFFFFF, 0);
            fullAlbum.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fbl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fbl.topMargin = dp(3);
            left.addView(fullAlbum, fbl);
            body.addView(left, lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.92f));
            LinearLayout.LayoutParams lsl = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.08f);
            lsl.leftMargin = dp(24);
            body.addView(lyricWrap, lsl);
            FrameLayout.LayoutParams bl = fmargins(flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                    dp(64), padTop + dp(60), dp(64), dp(140));
            playerOverlay.addView(body, bl);
        } else {
            LinearLayout body = new LinearLayout(act);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setGravity(Gravity.CENTER_HORIZONTAL);
            fullCover = new CoverView(act);
            fullCover.setRadiusDp(22);
            int pcv = Math.min(dp(330), (int) (getWidth() * 0.47f));
            body.addView(fullCover, lp(pcv, pcv));
            fullTitle = tv("", 22f, TEXT, 1);
            fullTitle.setGravity(Gravity.CENTER);
            fullTitle.setMaxLines(1);
            fullTitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams ftl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ftl.topMargin = dp(20); ftl.leftMargin = dp(12); ftl.rightMargin = dp(12);
            body.addView(fullTitle, ftl);
            fullArtist = tv("", 14f, 0xCCFFFFFF, 0);
            fullArtist.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fal = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fal.topMargin = dp(6);
            body.addView(fullArtist, fal);
            fullAlbum = tv("", 12f, 0x88FFFFFF, 0);
            fullAlbum.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fbl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fbl.topMargin = dp(3);
            body.addView(fullAlbum, fbl);
            LinearLayout.LayoutParams lsl = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            lsl.topMargin = dp(14);
            body.addView(lyricWrap, lsl);
            FrameLayout.LayoutParams bl = fmargins(flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                    dp(28), padTop + dp(58), dp(28), dp(148));
            playerOverlay.addView(body, bl);
        }

        // bottom controls
        LinearLayout bottom = new LinearLayout(act);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(28), dp(8), dp(28), dp(10));
        LinearLayout timeRow = new LinearLayout(act);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        fullCur = tv("00:00", 11.5f, 0xCCFFFFFF, 0);
        fullDur = tv("00:00", 11.5f, 0xCCFFFFFF, 0);
        timeRow.addView(fullCur, lp(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        fullBar = new ParallelManager.FluidBar(act);
        fullBar.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
        fullBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        fullBar.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        fullBar.setMax(1000);
        fullBar.setOnSeekBarChangeListener(new ParallelManager.FluidBar.Listener() {
            public void onProgressChanged(ParallelManager.FluidBar b, int p, boolean fromUser) {
                if (fromUser) {
                    long d = totalDur();
                    if (fullCur != null && d > 0) fullCur.setText(fmt(d * p / 1000));
                }
            }
            public void onStartTrackingTouch(ParallelManager.FluidBar b) { barTracking = true; }
            public void onStopTrackingTouch(ParallelManager.FluidBar b) {
                barTracking = false;
                seekTo((long) totalDur() * b.getProgress() / 1000);
            }
        });
        LinearLayout.LayoutParams fbl = lp(0, dp(30), 1f);
        fbl.leftMargin = dp(8); fbl.rightMargin = dp(8);
        timeRow.addView(fullBar, fbl);
        fullDur.setGravity(Gravity.END);
        timeRow.addView(fullDur, lp(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        bottom.addView(timeRow, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        LinearLayout ctrl = new LinearLayout(act);
        ctrl.setOrientation(LinearLayout.HORIZONTAL);
        ctrl.setGravity(Gravity.CENTER_VERTICAL | Gravity.CENTER_HORIZONTAL);
        fullModeBtn = tv(playModeLabel(readPlayMode(act)), 12f, 0xCCFFFFFF, 1);
        fullModeBtn.setGravity(Gravity.CENTER);
        fullModeBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
        glassPill(fullModeBtn, false);
        addClicks(fullModeBtn, new Runnable() { public void run() { cyclePlayMode(); } });
        LinearLayout.LayoutParams fmlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fmlp.rightMargin = dp(20);
        ctrl.addView(fullModeBtn, fmlp);
        IconView prev = new IconView(act, IC_PREV);
        prev.setColor(0xFFFFFFFF);
        FrameLayout prevWrap = glassIconButton(prev, 50, 27, false);
        ctrl.addView(prevWrap, lp(dp(50), dp(50)));
        addClicks(prevWrap, new Runnable() { public void run() { prevSong(); } });
        fullPlay = new IconView(act, IC_PLAY);
        fullPlay.setColor(0xFFFFFFFF);
        FrameLayout playWrap = glassIconButton(fullPlay, 68, 34, true);
        LinearLayout.LayoutParams pwl = lp(dp(68), dp(68));
        pwl.leftMargin = dp(28); pwl.rightMargin = dp(28);
        ctrl.addView(playWrap, pwl);
        addClicks(playWrap, new Runnable() { public void run() { togglePlay(); } });
        IconView next = new IconView(act, IC_NEXT);
        next.setColor(0xFFFFFFFF);
        FrameLayout nextWrap = glassIconButton(next, 50, 27, false);
        ctrl.addView(nextWrap, lp(dp(50), dp(50)));
        addClicks(nextWrap, new Runnable() { public void run() { nextSong(); } });
        fullQueueBtn = tv(playQueueCountLabel(), 12f, 0xCCFFFFFF, 1);
        fullQueueBtn.setGravity(Gravity.CENTER);
        fullQueueBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
        glassPill(fullQueueBtn, false);
        addClicks(fullQueueBtn, new Runnable() { public void run() { showQueueDialog(); } });
        LinearLayout.LayoutParams fqlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fqlp.leftMargin = dp(20);
        ctrl.addView(fullQueueBtn, fqlp);
        bottom.addView(ctrl, lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(74)));

        FrameLayout.LayoutParams bottomLp = flp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        playerOverlay.addView(bottom, bottomLp);

        // Restore already loaded lyrics after an orientation rebuild.
        if (lrc != null) {
            buildLyricRows(lrc);
            lyricIdx = -2;
        } else if (current != null) {
            String key = current.title + "\n" + current.artist;
            if (key.equals(lyricKey) && !lyricLoading) {
                lyricList.removeAllViews();
                fullLyricStatus = tv("\u6682\u65e0\u6b4c\u8bcd", 15f, SUB, 0);
                fullLyricStatus.setGravity(Gravity.CENTER);
                lyricList.addView(fullLyricStatus, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));
            }
        }
        requestLyric();
        updatePlayIcon();
        updateFullProgress();
        updateQualityChip();
    }

    void updateFullMeta() {
        if (fullCover == null || current == null) return;
        fullCover.setCover(current.cover);
        if (fullTitle != null) fullTitle.setText(current.title);
        if (fullArtist != null) fullArtist.setText(current.artist);
        if (fullAlbum != null) fullAlbum.setText(current.album);
        updateFullActions();
        updateFullProgress();
    }

    void updateFullActions() {
        if (fullHeart != null) updateHeartView(fullHeart, isLiked(current));
        if (fullTogetherBtn != null) {
            boolean inRoom = !TextUtils.isEmpty(togetherGid);
            fullTogetherBtn.setText(inRoom ? "\u4e00\u8d77\u542c\u4e2d" : "\u4e00\u8d77\u542c");
            glassPill(fullTogetherBtn, inRoom);
        }
    }

    void copyTogetherLink(boolean toast) {
        if (TextUtils.isEmpty(togetherLink)) return;
        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("\u4e00\u8d77\u542c\u9080\u8bf7", togetherLink));
            if (toast) Toast.makeText(act, "\u9080\u8bf7\u94fe\u63a5\u5df2\u590d\u5236\uff0c\u53d1\u7ed9\u597d\u53cb\u5373\u53ef\u52a0\u5165", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Log.w(TAG, "copyTogetherLink fail", t);
        }
    }

    void startTogetherHeartbeat() {
        stopTogetherHeartbeat();
        if (TextUtils.isEmpty(togetherGid)) return;
        Runnable r = new Runnable() {
            public void run() {
                final String gid = togetherGid;
                if (TextUtils.isEmpty(gid)) return;
                new Thread(new Runnable() {
                    public void run() {
                        togetherHeartbeat(act, readAccount(), gid);
                    }
                }, "kg-together-hb").start();
                ui.postDelayed(this, 50000);
            }
        };
        togetherHeartbeat = r;
        ui.postDelayed(r, 50000);
    }

    void stopTogetherHeartbeat() {
        if (togetherHeartbeat != null) {
            try { ui.removeCallbacks(togetherHeartbeat); } catch (Throwable ignore) { }
            togetherHeartbeat = null;
        }
    }

    void showTogetherDialog() {
        Account ac = readAccount();
        if (!ac.ok()) {
            Toast.makeText(act, "\u8bf7\u5148\u767b\u5f55", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!TextUtils.isEmpty(togetherGid)) {
            showTogetherInfoDialog();
            return;
        }
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(26), dp(20), dp(26), dp(18));
        panel.setClickable(true);
        TextView title = tv("\u4e00\u8d77\u542c", 18f, TEXT, 1);
        panel.addView(title);
        TextView desc = tv("\u521b\u5efa\u4e00\u4e2a\u4e00\u8d77\u542c\u623f\u95f4\uff0c\u751f\u6210\u9080\u8bf7\u94fe\u63a5\u5e76\u590d\u5236\u5230\u526a\u8d34\u677f\u3002\n\u597d\u53cb\u6253\u5f00\u94fe\u63a5\u5373\u53ef\u52a0\u5165\u4f60\u7684\u4e00\u8d77\u542c\u3002", 13f, SUB, 0);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(12); dlp.bottomMargin = dp(18);
        panel.addView(desc, dlp);
        LinearLayout btns = new LinearLayout(act);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.RIGHT);
        TextView cancel = tv("\u53d6\u6d88", 13.5f, 0xCCFFFFFF, 1);
        cancel.setPadding(dp(18), dp(10), dp(18), dp(10));
        glassPill(cancel, false);
        addClicks(cancel, new Runnable() { public void run() { dlg.dismiss(); } });
        TextView ok = tv("\u521b\u5efa\u623f\u95f4", 13.5f, 0xFFFFFFFF, 1);
        ok.setPadding(dp(22), dp(10), dp(22), dp(10));
        GradientDrawable og = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(GREEN, 0xDD), withAlpha(GREEN, 0x88)});
        og.setCornerRadius(dp(16));
        og.setStroke(dp(1), withAlpha(GREEN, 0xFF));
        ok.setBackground(og);
        LinearLayout.LayoutParams olp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = dp(12);
        btns.addView(cancel);
        btns.addView(ok, olp);
        panel.addView(btns, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addClicks(ok, new Runnable() { public void run() { dlg.dismiss(); createTogetherAsync(); } });
        dim.addView(panel, flp(dp(460), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
    }

    void createTogetherAsync() {
        Toast.makeText(act, "\u6b63\u5728\u521b\u5efa\u4e00\u8d77\u542c\u623f\u95f4\u2026", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                Account a2 = readAccount();
                final String gid = createTogetherRoom(act, a2);
                ui.post(new Runnable() {
                    public void run() {
                        if (TextUtils.isEmpty(gid)) {
                            Toast.makeText(act, "\u521b\u5efa\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u7f51\u7edc\u540e\u91cd\u8bd5", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        togetherGid = gid;
                        togetherLink = "https://activity.kugou.com/concept/v-de1ad3a0/studyroom_share.html?id=" + gid;
                        updateFullActions();
                        copyTogetherLink(true);
                        startTogetherHeartbeat();
                        showTogetherInfoDialog();
                    }
                });
            }
        }, "kg-together-create").start();
    }

    void showTogetherInfoDialog() {
        if (TextUtils.isEmpty(togetherLink)) return;
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout dim = new FrameLayout(act);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        addClicks(dim, new Runnable() { public void run() { dlg.dismiss(); } });
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(CARD2, 0xF2), withAlpha(BG2, 0xF5)});
        pg.setCornerRadius(dp(22));
        pg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pg);
        panel.setPadding(dp(26), dp(20), dp(26), dp(18));
        panel.setClickable(true);
        TextView title = tv("\u4e00\u8d77\u542c\u623f\u95f4\u5df2\u521b\u5efa", 18f, TEXT, 1);
        panel.addView(title);
        TextView sub = tv("\u9080\u8bf7\u94fe\u63a5\uff08\u5df2\u590d\u5236\uff09", 12f, SUB, 0);
        LinearLayout.LayoutParams slp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(12); slp.bottomMargin = dp(6);
        panel.addView(sub, slp);
        TextView link = tv(togetherLink, 13f, GREEN, 0);
        link.setPadding(dp(12), dp(10), dp(12), dp(10));
        link.setBackground(ParallelManager.pill(act, 0x22FFFFFF, 12));
        link.setTextIsSelectable(true);
        panel.addView(link, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout btns = new LinearLayout(act);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.RIGHT);
        TextView exit = tv("\u9000\u51fa\u623f\u95f4", 13f, 0xFFFF8A8A, 1);
        exit.setPadding(dp(16), dp(10), dp(16), dp(10));
        glassPill(exit, false);
        addClicks(exit, new Runnable() {
            public void run() {
                dlg.dismiss();
                exitTogetherRoom();
            }
        });
        TextView copy = tv("\u590d\u5236\u9080\u8bf7\u94fe\u63a5", 13f, 0xFFFFFFFF, 1);
        copy.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable og = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(GREEN, 0xDD), withAlpha(GREEN, 0x88)});
        og.setCornerRadius(dp(16));
        og.setStroke(dp(1), withAlpha(GREEN, 0xFF));
        copy.setBackground(og);
        addClicks(copy, new Runnable() { public void run() { copyTogetherLink(true); } });
        LinearLayout.LayoutParams clp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(10);
        btns.addView(exit);
        btns.addView(copy, clp);
        LinearLayout.LayoutParams blp = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(18);
        panel.addView(btns, blp);
        dim.addView(panel, flp(dp(520), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(dim);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.show();
    }

    void exitTogetherRoom() {
        final String gid = togetherGid;
        stopTogetherHeartbeat();
        togetherGid = "";
        togetherLink = "";
        updateFullActions();
        if (TextUtils.isEmpty(gid)) return;
        Toast.makeText(act, "\u5df2\u9000\u51fa\u4e00\u8d77\u542c", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                dismissTogetherRoom(act, readAccount(), gid);
            }
        }, "kg-together-dismiss").start();
    }

    void updateFullProgress() {
        if (fullBar == null || fullCur == null) return;
        long dur = totalDur(), pos = currentPos();
        if (!barTracking) {
            fullCur.setText(fmt(pos));
            fullDur.setText(fmt(dur));
            fullBar.setProgress(dur > 0 ? (int) (pos * 1000 / dur) : 0);
        }
        int idx = -1;
        if (lrc != null) idx = lrc.indexAt(pos + ParallelManager.Lyrics.OFFSET_MS);
        if (idx != lyricIdx) {
            lyricIdx = idx;
            boolean locked = lyricDragging || lyricFree || lyricReturning;
            if (!locked) applyLyricHighlight(idx, true);
        }
    }

    int currentLyricIndex() {
        if (lrc == null) return -1;
        return lrc.indexAt(currentPos() + ParallelManager.Lyrics.OFFSET_MS);
    }

    void requestLyric() {
        if (current == null) return;
        String key = current.title + "\n" + current.artist;
        if (key.equals(lyricKey)) return;
        lyricKey = key;
        cancelLyricInteraction();
        lrc = null;
        lyricIdx = -2;
        lyricLoading = true;
        lyricRows.clear();
        hideLyricCursor();
        if (lyricList != null) {
            lyricList.removeAllViews();
            fullLyricStatus = tv("\u6b63\u5728\u52a0\u8f7d\u6b4c\u8bcd\u2026", 15f, SUB, 0);
            fullLyricStatus.setGravity(Gravity.CENTER);
            lyricList.addView(fullLyricStatus, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));
        }
        final String fk = key;
        ParallelManager.Lyrics.fetch(act, current.title, current.artist, current.durationMs, current.hash, new ParallelManager.Lyrics.Cb() {
            public void onResult(final ParallelManager.Lyrics.Lrc r) {
                ui.post(new Runnable() {
                    public void run() {
                        if (!fk.equals(lyricKey)) return;
                        lyricLoading = false;
                        lrc = r;
                        lyricIdx = -2;
                        cancelLyricInteraction();
                        buildLyricRows(r);
                        if (playerOpen) updateFullProgress();
                    }
                });
            }
        });
    }

    void buildLyricRows(ParallelManager.Lyrics.Lrc r) {
        if (lyricList == null) return;
        lyricList.removeAllViews();
        lyricRows.clear();
        if (r == null || r.n == 0) {
            hideLyricCursor();
            fullLyricStatus = tv("\u6682\u65e0\u6b4c\u8bcd", 15f, SUB, 0);
            fullLyricStatus.setGravity(Gravity.CENTER);
            lyricList.addView(fullLyricStatus, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));
            return;
        }
        for (int i = 0; i < r.n; i++) {
            TextView t = tv(r.lines[i], 16f, 0x66FFFFFF, 0);
            t.setGravity(Gravity.CENTER);
            t.setLineSpacing(dp(4), 1f);
            t.setPadding(dp(8), dp(7), dp(8), dp(7));
            lyricList.addView(t, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            lyricRows.add(t);
        }
        hideLyricCursor();
    }

    int maxLyricScroll() {
        if (lyricList == null || lyricScroll == null) return 0;
        return Math.max(0, lyricList.getHeight() - lyricScroll.getHeight());
    }

    int lyricCursorColor() {
        int r = 255 - Color.red(GREEN);
        int g = 255 - Color.green(GREEN);
        int b = 255 - Color.blue(GREEN);
        int inv = Color.rgb(r, g, b);
        return withAlpha(ParallelManager.blend(inv, 0xFFFFFFFF, 0.22f), 0xE6);
    }

    int lyricCursorY() {
        return lyricWrap == null ? 0 : lyricWrap.getHeight() / 2;
    }

    int lyricCenterY(int idx) {
        if (idx < 0 || idx >= lyricRows.size() || lyricScroll == null) return 0;
        View v = lyricRows.get(idx);
        int y = v.getTop() + v.getHeight() / 2 - lyricCursorY();
        return Math.max(0, Math.min(y, maxLyricScroll()));
    }

    void showLyricCursor() {
        if (lyricDash != null) lyricDash.setVisibility(View.VISIBLE);
        if (lyricCursorTime != null) lyricCursorTime.setVisibility(View.VISIBLE);
    }

    void hideLyricCursor() {
        if (lyricDash != null) lyricDash.setVisibility(View.GONE);
        if (lyricCursorTime != null) lyricCursorTime.setVisibility(View.GONE);
    }

    void updateLyricCursorSelection() {
        if (lrc == null || lyricRows.isEmpty() || lyricScroll == null || lyricWrap == null) return;
        float cursorContentY = lyricScroll.getScrollY() + lyricCursorY();
        int idx = -1;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < lyricRows.size(); i++) {
            View v = lyricRows.get(i);
            float mid = v.getTop() + v.getHeight() / 2f;
            float dist = Math.abs(mid - cursorContentY);
            if (dist < best) {
                best = dist;
                idx = i;
            }
        }
        if (idx < 0 || idx >= lrc.n) return;
        if (lyricCursorTime != null) lyricCursorTime.setText(fmt(lrc.times[idx]));
        if (idx != lyricSelIdx) {
            lyricSelIdx = idx;
            applyLyricScrubHighlight(idx);
            showLyricChip(idx);
        }
    }

    void applyLyricScrubHighlight(int idx) {
        for (int i = 0; i < lyricRows.size(); i++) {
            TextView t = lyricRows.get(i);
            boolean sel = i == idx;
            t.setTextSize(16f);
            t.setTextColor(sel ? 0xFFFFFFFF : (i == idx - 1 || i == idx + 1 ? 0x99FFFFFF : 0x55FFFFFF));
            t.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.NORMAL);
        }
    }

    void showLyricChip(int idx) {
        if (lyricSeekChip == null) return;
        String s = "\u53cc\u51fb\u4ece\u8be5\u5904\u542c";
        if (lrc != null && idx >= 0 && idx < lrc.n) s += " \u00b7 " + fmt(lrc.times[idx]);
        lyricSeekChip.setText(s);
        lyricSeekChip.setVisibility(View.VISIBLE);
        lyricSeekChip.bringToFront();
    }

    void hideLyricChip() {
        if (lyricSeekChip != null) lyricSeekChip.setVisibility(View.GONE);
    }

    void chooseLyricFromSelection() {
        if (lrc == null || lyricSelIdx < 0 || lyricSelIdx >= lrc.n) return;
        final int target = lyricSelIdx;
        long ms = lrc.times[target];
        cancelLyricReturnTimer();
        cancelLyricAnim();
        lyricFree = false;
        lyricDragging = false;
        lyricSelIdx = -1;
        hideLyricChip();
        hideLyricCursor();
        seekTo(ms);
        QqHdPlayerService svc = QqHdPlayerService.inst;
        boolean nowPlaying = svc != null && svc.current == current ? svc.playing : playing;
        if (!nowPlaying) resume();
        lyricIdx = target;
        applyLyricHighlight(target, false);
        animateLyricToIndex(target, new Runnable() {
            public void run() {
                lyricIdx = -2;
            }
        });
    }

    void cancelLyricReturnTimer() {
        if (lyricReturnTask != null) {
            ui.removeCallbacks(lyricReturnTask);
            lyricReturnTask = null;
        }
    }

    void cancelLyricAnim() {
        ValueAnimator a = lyricAnim;
        lyricAnim = null;
        if (a != null) {
            a.removeAllUpdateListeners();
            a.removeAllListeners();
            a.cancel();
        }
        lyricReturning = false;
    }

    void cancelLyricInteraction() {
        cancelLyricReturnTimer();
        cancelLyricAnim();
        lyricDragging = false;
        lyricFree = false;
        lyricReturning = false;
        lyricMoved = false;
        lyricSelIdx = -1;
        hideLyricChip();
        hideLyricCursor();
    }

    void scheduleLyricReturn() {
        cancelLyricReturnTimer();
        lyricReturnTask = new Runnable() {
            public void run() {
                lyricReturnTask = null;
                if (!playerOpen) return;
                autoReturnLyric();
            }
        };
        ui.postDelayed(lyricReturnTask, 5000);
    }

    void autoReturnLyric() {
        if (lrc == null || lyricRows.isEmpty()) return;
        lyricDragging = false;
        lyricFree = false;
        lyricSelIdx = -1;
        hideLyricChip();
        hideLyricCursor();
        final int cur = currentLyricIndex();
        animateLyricToIndex(cur, new Runnable() {
            public void run() {
                if (!playerOpen) return;
                lyricIdx = cur;
                applyLyricHighlight(cur, false);
            }
        });
    }

    void animateLyricToIndex(final int idx, final Runnable end) {
        if (lyricScroll == null || lyricRows.isEmpty()) {
            if (end != null) end.run();
            return;
        }
        final int targetY = idx < 0 ? 0 : lyricCenterY(idx);
        final int fromY = lyricScroll.getScrollY();
        cancelLyricAnim();
        int dy = targetY - fromY;
        if (Math.abs(dy) <= 1) {
            lyricScroll.scrollTo(0, targetY);
            lyricReturning = false;
            if (end != null) end.run();
            return;
        }
        float avg = lyricList.getHeight() / (float) Math.max(1, lyricRows.size());
        int lineDelta = Math.max(1, Math.round(Math.abs(dy) / Math.max(1f, avg)));
        // 24 行以内按 0.1s/3 行的速度；超过 24 行压缩到 0.8s 内滚完。
        int dur = lineDelta <= 24 ? Math.round(lineDelta * 100f / 3f) : 800;
        if (dur < 120) dur = 120;
        if (dur > 800) dur = 800;
        lyricReturning = true;
        final ValueAnimator anim = ValueAnimator.ofInt(fromY, targetY);
        anim.setDuration(dur);
        anim.setInterpolator(new DecelerateInterpolator(1.5f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) {
                if (lyricAnim != anim) return;
                lyricScroll.scrollTo(0, (Integer) a.getAnimatedValue());
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            public void onAnimationEnd(Animator a) {
                if (lyricAnim != anim) return;
                lyricAnim = null;
                lyricReturning = false;
                if (end != null) end.run();
            }
        });
        lyricAnim = anim;
        anim.start();
    }

    void applyLyricHighlight(int idx, boolean scroll) {
        if (lyricRows.isEmpty()) return;
        for (int i = 0; i < lyricRows.size(); i++) {
            TextView t = lyricRows.get(i);
            boolean cur = i == idx;
            t.setTextSize(cur ? 22f : 16f);
            t.setTextColor(cur ? 0xFFFFFFFF : (i == idx - 1 || i == idx + 1 ? 0x99FFFFFF : 0x55FFFFFF));
            t.setTypeface(android.graphics.Typeface.DEFAULT, cur ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }
        if (scroll && idx >= 0 && idx < lyricRows.size() && lyricScroll != null) {
            final int targetIdx = idx;
            lyricScroll.post(new Runnable() {
                public void run() {
                    if (lyricScroll != null) lyricScroll.smoothScrollTo(0, lyricCenterY(targetIdx));
                }
            });
        }
    }

    // =============================================================
    //  Ticker
    // =============================================================
    final Runnable ticker = new Runnable() {
        public void run() {
            try { tick(); } catch (Throwable t) { Log.w(TAG, "tick", t); }
            ui.postDelayed(this, 250);
        }
    };

    void startTick() {
        if (ticking) return;
        ticking = true;
        ui.postDelayed(ticker, 300);
    }

    void tick() {
        if (QqHdPlayerService.inst != null) {
            syncStateFromService();
        } else if (current != null) {
            updateMini();
            if (playerOpen) updateFullProgress();
        }
        pushStatusLyric();
    }

    void pushStatusLyric() {
        QqHdPlayerService svc = QqHdPlayerService.inst;
        if (svc == null) return;
        String line = "";
        if (lrc != null && current != null) {
            int idx = lrc.indexAt(currentPos() + ParallelManager.Lyrics.OFFSET_MS);
            if (idx >= 0 && idx < lrc.n && lrc.lines != null && idx < lrc.lines.length) line = lrc.lines[idx];
            svc.setDesktopLyrics(lrc.lines, lrc.times);
        } else {
            svc.setDesktopLyrics(null, null);
        }
        svc.setStatusLyric(line);
    }

    public void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        ticking = false;
        ui.removeCallbacks(ticker);
        QqHdPlayerService.clearListener(svcListener);
    }

    public void onReattach() {
        if (getParent() == null) return;
        layoutMode(getWidth() > getHeight() && !isMulti());
        attachServiceListener();
    }
}