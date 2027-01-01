package com.maoge.tv;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SettingsActivity extends BaseActivity {

    private static final int REQ_LOCAL_LIVE = 1001;
    private static final int REQ_LOCAL_VOD = 1003;
    private static final int REQ_LOCAL_BG = 1004;
    /** 电视端自带文件浏览需要的存储读取权限。 */
    private static final int REQ_PICK_PERM = 1005;
    private int pendingPickReq = REQ_LOCAL_BG;

    // 两类接口：具体是普通源还是脚本，由软件按地址判断
    private static final String SOURCE_LIVE = "live";
    private static final String SOURCE_VOD = "vod";

    /** 设置页二维码指向的软件下载页。 */
    private static final String REPO_QR_URL =
            "https://wj.lmlcyp.ccwu.cc/?p=%E8%8C%82%E5%93%A5%E5%BD%B1%E8%A7%86%2F";

    private EditText etLive;
    private EditText etVod;
    private LinearLayout listCustom;
    private LinearLayout mirrorChips;
    private TextView tvSpeedTestResult;
    private TextView tvAutoUpdate;
    private LinearLayout backgroundStyleChips;
    private View backgroundPreview;
    private TextView tvBackgroundAlpha;
    private TextView tvPlayerEngine;
    private TextView tvWebKernel;
    private TextView tvDefaultLive;
    private TextView tvDefaultVod;
    private LinearLayout columnLeft;
    private LinearLayout columnRight;
    private final List<TextView> chipViews = new ArrayList<>();
    private final List<TextView> backgroundStyleViews = new ArrayList<>();
    private boolean speedTesting = false;

    /** X5 准备的进度框与超时控制，避免点击后没有任何可见反馈。 */
    private AlertDialog x5Dialog;
    private boolean x5Running = false;
    private boolean x5LocalInstalling = false;
    private boolean x5ResetDone = false;
    private int x5LastDownloadCode = 0;
    private int x5LastInstallCode = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable x5Timeout = () ->
            finishX5(false, "等待腾讯下载 / 安装回调超时");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        etLive = findViewById(R.id.etLive);
        etVod = findViewById(R.id.etVod);
        listCustom = findViewById(R.id.listCustom);
        columnLeft = findViewById(R.id.columnLeft);
        columnRight = findViewById(R.id.columnRight);
        fill();
        bindVersion();
        bindUpdatePanel();
        bindBackgroundPanel();
        bindPlayerPanel();
        bindWebPanel();
        bindDefaultPanel();

        Button save = findViewById(R.id.btnSave);
        Button def = findViewById(R.id.btnDefault);
        Button clear = findViewById(R.id.btnClear);

        save.setOnClickListener(v -> saveAndAdd());
        findViewById(R.id.btnQrLive).setOnClickListener(v ->
                scanSource(SOURCE_LIVE, "手机添加直播接口", "m3u / txt / json / js / py 地址均可"));
        findViewById(R.id.btnQrVod).setOnClickListener(v ->
                scanSource(SOURCE_VOD, "手机添加点播接口", "json / txt / js / py 地址均可"));
        findViewById(R.id.btnLocalLive).setOnClickListener(v -> pickLocal(REQ_LOCAL_LIVE));
        findViewById(R.id.btnLocalVod).setOnClickListener(v -> pickLocal(REQ_LOCAL_VOD));
        def.setOnClickListener(v -> {
            Prefs.restoreBuiltin(this);
            etLive.setText("");
            etVod.setText("");
            buildCustomList();
            invalidateSources();
            Util.toast(this, "已恢复内置源，自定义接口已全部清空");
        });
        clear.setOnClickListener(v -> {
            clearAllCaches();
            Util.toast(this, "缓存已清空，下次进入点播会重新扫描当前线路");
        });
    }

    @Override
    protected boolean dpadFocusFallback() {
        return true;
    }

    /**
     * 设置页双列遥控导航：左列向下始终留在左列，右列同理；左右键才跨列；
     * 底部的整行区域（二维码、保存按钮）不分列，上下左右都可以选。
     */
    @Override
    protected View findDirectFocus(View current, int direction) {
        if (current == null) return null;
        // 输入框里还有文字可编辑时，左右键留给光标；无法再移动才切换焦点
        if (current instanceof EditText) {
            EditText edit = (EditText) current;
            int sel = edit.getSelectionStart();
            if (direction == View.FOCUS_LEFT && sel > 0) return null;
            if (direction == View.FOCUS_RIGHT && sel < edit.getText().length()) return null;
        }
        // 不透明度滑条：左右键用于调节
        if (current instanceof SeekBar
                && (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT)) {
            return null;
        }
        List<View> all = new ArrayList<>();
        collectFocusTargets(getWindow().getDecorView(), all);
        if (all.isEmpty()) return null;
        Rect now = bounds(current);
        boolean inLeft = isUnder(columnLeft, current);
        boolean inRight = isUnder(columnRight, current);

        if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
            // 同一行内先横移（列内按钮、底部按钮、横向 chip 都适用），没有才跨列
            View best = null;
            double bestScore = Double.MAX_VALUE;
            for (View v : all) {
                if (v == current) continue;
                Rect r = bounds(v);
                if (r.top >= now.bottom || r.bottom <= now.top) continue;
                int dx = r.centerX() - now.centerX();
                if (direction == View.FOCUS_RIGHT && dx <= 0) continue;
                if (direction == View.FOCUS_LEFT && dx >= 0) continue;
                double score = Math.abs(dx) + Math.abs(r.centerY() - now.centerY()) * 0.5;
                if (score < bestScore) {
                    best = v;
                    bestScore = score;
                }
            }
            return best != null ? best : current;
        }

        List<View> scope;
        if (inLeft) scope = columnViews(columnLeft);
        else if (inRight) scope = columnViews(columnRight);
        else scope = all;
        View best = verticalNeighbor(current, now, scope, direction);
        if (best == null && (inLeft || inRight)) {
            // 列到底：进入下方不分左右的一整行区域
            List<View> full = new ArrayList<>();
            for (View v : all) {
                if (!isUnder(columnLeft, v) && !isUnder(columnRight, v)) full.add(v);
            }
            best = verticalNeighbor(current, now, full, direction);
        }
        // 找不到目标时留在原地，避免跑到另一列
        return best != null ? best : current;
    }

    /** 垂直方向最近的候选：必须整行越过当前行，避免在同排按钮间来回跳。 */
    private View verticalNeighbor(View current, Rect now, List<View> scope, int direction) {
        View best = null;
        int bestDy = Integer.MAX_VALUE;
        int bestDx = Integer.MAX_VALUE;
        for (View v : scope) {
            if (v == current) continue;
            Rect r = bounds(v);
            int dy;
            if (direction == View.FOCUS_DOWN) {
                if (r.top < now.bottom - dp(1)) continue;
                dy = r.top - now.bottom;
            } else {
                if (r.bottom > now.top + dp(1)) continue;
                dy = now.top - r.bottom;
            }
            int dx = Math.abs(r.centerX() - now.centerX());
            if (dy < bestDy || (dy == bestDy && dx < bestDx)) {
                best = v;
                bestDy = dy;
                bestDx = dx;
            }
        }
        return best;
    }

    private static Rect bounds(View v) {
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        return new Rect(xy[0], xy[1], xy[0] + v.getWidth(), xy[1] + v.getHeight());
    }

    private static boolean isUnder(View parent, View child) {
        if (parent == null || child == null) return false;
        View v = child;
        while (v != null) {
            if (v == parent) return true;
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }

    private static List<View> columnViews(View column) {
        List<View> out = new ArrayList<>();
        if (column != null) collectFocusTargets(column, out);
        return out;
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        dismissX5Progress();
        super.onDestroy();
    }

    private void invalidateSources() {
        VodCatalog.clear(this);
        LiveCache.clear(this);
        Prefs.clearBadSites(this);
        PySpider.clear();
        JarSpider.clear(this);
    }

    private void clearAllCaches() {
        invalidateSources();
        Glide.get(this).clearMemory();
        new Thread(() -> Glide.get(getApplicationContext()).clearDiskCache()).start();
    }

    /** 说明里的版本号取实际安装版本，避免和构建号不一致。 */
    private void bindVersion() {
        TextView about = findViewById(R.id.tvAbout);
        if (about == null) return;
        String vn = "";
        try {
            vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        about.setText(getString(R.string.about_text, "v" + (vn == null ? "" : vn)));
    }

    private void bindPlayerPanel() {
        tvPlayerEngine = findViewById(R.id.tvPlayerEngine);
        refreshPlayerEngine();
        tvPlayerEngine.setOnClickListener(v -> {
            String current = Prefs.playerEngine(this);
            String next = Prefs.PLAYER_AUTO.equals(current) ? Prefs.PLAYER_EXO
                    : Prefs.PLAYER_EXO.equals(current) ? Prefs.PLAYER_SYSTEM : Prefs.PLAYER_AUTO;
            Prefs.setPlayerEngine(this, next);
            refreshPlayerEngine();
            Util.toast(this, "播放内核：" + Prefs.playerEngineLabel(this));
        });
    }

    private void refreshPlayerEngine() {
        if (tvPlayerEngine != null) tvPlayerEngine.setText(Prefs.playerEngineLabel(this));
    }

    /** 网页内核状态。 */
    private void bindWebPanel() {
        tvWebKernel = findViewById(R.id.tvWebKernel);
        refreshWebKernel();
        tvWebKernel.setOnClickListener(v -> showWebKernelDialog());
        // X5 在后台异步准备，稍后再刷新一次状态
        tvWebKernel.postDelayed(this::refreshWebKernel, 4000);
    }

    /** 当前实际可用的网页内核：X5 就绪优先展示，否则显示系统 WebView 版本。 */
    /** X5 内核版本；0 表示尚未就绪。 */
    private int x5Version() {
        try {
            return com.tencent.smtt.sdk.QbSdk.canLoadX5(this)
                    ? Math.max(0, com.tencent.smtt.sdk.QbSdk.getTbsVersion(this)) : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    private String webKernelLabel() {
        int v = x5Version();
        if (v > 0) return "X5 " + v;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                PackageInfo pi = android.webkit.WebView.getCurrentWebViewPackage();
                if (pi != null && pi.versionName != null) return "系统 " + pi.versionName;
            } catch (Throwable ignored) {
            }
        }
        return "系统 WebView";
    }

    private void refreshWebKernel() {
        if (tvWebKernel != null) tvWebKernel.setText(webKernelLabel());
    }

    private void showWebKernelDialog() {
        String[] items = {"X5 调试页安装（自动匹配系统，推荐）", "准备 / 更新 X5 内核",
                "清除本软件 X5 后重下（需重启）", "从地址安装 X5 内核", "从本地文件安装 X5 内核",
                "X5 状态诊断", "打开系统 WebView 设置", "为什么不能自动升级"};
        new AlertDialog.Builder(this)
                .setTitle("网页内核：" + webKernelLabel())
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            openX5DebugPage();
                            break;
                        case 1:
                            prepareX5();
                            break;
                        case 2:
                            resetX5ForRepair();
                            break;
                        case 3:
                            installX5FromUrl();
                            break;
                        case 4:
                            installX5FromLocal();
                            break;
                        case 5:
                            showX5Diagnostic();
                            break;
                        case 6:
                            openWebViewSettings();
                            break;
                        default:
                            Util.toast(this, "系统 WebView / Chrome 属于系统应用，安装包必须由你在系统弹窗里确认；"
                                    + "应用只能检测版本并带你到设置页，无法静默安装。");
                            break;
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 修复“有内核登记但不能加载”：清理与初始化分开，重启后再下载，避免异步安装被中断。 */
    private void resetX5ForRepair() {
        if (x5Running) {
            Util.toast(this, "请先等待当前下载 / 安装结束");
            return;
        }
        if (x5ResetDone) {
            Util.toast(this, "已清除过，请先彻底退出并重启软件，再准备 X5");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清除本软件 X5 后重下")
                .setMessage("用于腾讯提示“无需下载”，但本软件仍不能加载 X5 的情况。\n\n"
                        + "只清除本软件下载的内核和下载状态，不删除其它软件的内核。"
                        + "清除后请彻底退出并重启软件，再点“准备 / 更新 X5 内核”。")
                .setPositiveButton("清除", (d, w) -> {
                    try {
                        com.tencent.smtt.sdk.QbSdk.reset(getApplicationContext());
                        x5ResetDone = true;
                        new AlertDialog.Builder(this)
                                .setTitle("清除完成")
                                .setMessage("请彻底退出并重启软件，然后进入：网页内核 → 准备 / 更新 X5 内核。")
                                .setPositiveButton("知道了", null)
                                .show();
                    } catch (Throwable t) {
                        Util.toast(this, "清除失败：" + t.getMessage());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 腾讯官方调试页会按设备与系统版本自动匹配内核，适合电视连不上默认下载地址的情况。 */
    private void openX5DebugPage() {
        try {
            Intent it = new Intent(this, WebActivity.class);
            it.putExtra("url", "http://debugtbs.qq.com");
            it.putExtra("name", "X5 调试页：点“安装线上内核”，装完重启本软件");
            startActivity(it);
            Util.toast(this, "在调试页安装线上内核后，重启软件再看网页内核是否变为 X5");
        } catch (Throwable t) {
            Util.toast(this, "无法打开调试页：" + t.getMessage());
        }
    }

    /** 自定义地址安装：电视访问不了腾讯服务器时，可填自己服务器上的内核包。 */
    private void installX5FromUrl() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(getPreferences(MODE_PRIVATE).getString("x5_core_addr", ""));
        input.setHint("版本号|内核地址，如 45738|https://…/tbs");
        input.setTextColor(ContextCompat.getColor(this, R.color.text));
        input.setHintTextColor(ContextCompat.getColor(this, R.color.text_faint));
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));

        // 地址输入都配扫码：长地址在电视上不好敲
        Button scan = new Button(this);
        scan.setText("扫码");
        scan.setTextSize(13);
        scan.setAllCaps(false);
        scan.setTextColor(ContextCompat.getColor(this, R.color.text));
        scan.setBackgroundResource(R.drawable.bg_btn);
        scan.setOnClickListener(v -> PhoneInput.show(this, "扫码填写内核地址",
                "手机扫码后输入 版本号|内核地址", input.getText().toString().trim(),
                text -> input.setText(text.trim())));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1f));
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        scanLp.setMarginStart(dp(8));
        row.addView(scan, scanLp);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        box.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("从地址安装 X5 内核")
                .setMessage("格式：版本号|地址，版本号是 5～6 位内核版本，需与本软件 TBS SDK（44286）匹配；"
                        + "地址较长时可用“扫码”在手机上粘贴。")
                .setView(box)
                .setPositiveButton("下载并安装", (d, w) -> {
                    String val = input.getText().toString().trim();
                    int sep = val.indexOf('|');
                    String url = sep > 0 ? val.substring(sep + 1).trim() : val;
                    final int version;
                    if (sep > 0) {
                        try {
                            version = Integer.parseInt(val.substring(0, sep).trim());
                        } catch (NumberFormatException e) {
                            Util.toast(this, "版本号必须是数字");
                            return;
                        }
                    } else {
                        // 只贴了地址：从文件名里取版本号，如 tbs_core_045738_…tbs
                        java.util.regex.Matcher m = java.util.regex.Pattern
                                .compile("(\\d{5,6})").matcher(url);
                        if (!m.find()) {
                            Util.toast(this, "请在地址里带上 5～6 位版本号，或按 版本号|地址 填写");
                            return;
                        }
                        version = Integer.parseInt(m.group(1));
                    }
                    if (!url.startsWith("http")) {
                        Util.toast(this, "地址需以 http/https 开头");
                        return;
                    }
                    getPreferences(MODE_PRIVATE).edit().putString("x5_core_addr", val).apply();
                    downloadX5(version, url);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void downloadX5(final int version, final String url) {
        x5Running = true;
        showX5Progress("正在下载内核…");
        handler.postDelayed(x5Timeout, 120_000L);
        new Thread(() -> {
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(url).openConnection();
                conn.setConnectTimeout(20_000);
                conn.setReadTimeout(60_000);
                conn.setInstanceFollowRedirects(true);
                conn.connect();
                if (conn.getResponseCode() != 200) throw new java.io.IOException("HTTP " + conn.getResponseCode());
                java.io.File out = new java.io.File(getFilesDir(), "x5_core.tbs");
                long total = conn.getContentLength();
                long read = 0;
                try (java.io.InputStream in = conn.getInputStream();
                     java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    long last = 0;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        read += n;
                        if (total > 0 && System.currentTimeMillis() - last > 800) {
                            last = System.currentTimeMillis();
                            final int pct = (int) (read * 100 / total);
                            handler.post(() -> updateX5Progress("正在下载内核：" + pct + "%"));
                        }
                    }
                }
                handler.post(() -> installLocalX5(version, out.getAbsolutePath()));
            } catch (Throwable t) {
                handler.post(() -> finishX5(false, "下载失败：" + t.getMessage()));
            }
        }, "x5-core-download").start();
    }

    /** 扫描 Download 等目录下的内核包，从文件名取版本号后本地安装。 */
    private void installX5FromLocal() {
        final java.util.List<java.io.File> found = new ArrayList<>();
        java.io.File[] dirs = new java.io.File[]{
                android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS),
                new java.io.File("/sdcard"), getExternalFilesDir(null), getFilesDir()};
        for (java.io.File dir : dirs) {
            if (dir == null || !dir.isDirectory()) continue;
            java.io.File[] fs = dir.listFiles();
            if (fs == null) continue;
            for (java.io.File f : fs) {
                String n = f.getName().toLowerCase(java.util.Locale.US);
                if ((n.endsWith(".tbs") || n.endsWith(".apk"))
                        && (n.startsWith("tbs") || n.contains("x5"))
                        && !found.contains(f)) found.add(f);
            }
        }
        if (found.isEmpty()) {
            Util.toast(this, "未找到内核包：请把 tbs_版本号_xxx.tbs 放到电视的 Download 目录");
            return;
        }
        String[] names = new String[found.size()];
        for (int i = 0; i < found.size(); i++) names[i] = found.get(i).getName();
        new AlertDialog.Builder(this)
                .setTitle("选择内核包")
                .setItems(names, (d, which) -> {
                    java.io.File f = found.get(which);
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("(\\d{5,6})").matcher(f.getName());
                    if (m.find()) {
                        installLocalX5(Integer.parseInt(m.group(1)), f.getAbsolutePath());
                    } else {
                        Util.toast(this, "文件名需包含 5～6 位版本号，例如 tbs_core_046000_xxx.tbs");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 本地安装是异步过程：必须等 onInstallFinish，不能立即 reset / init。 */
    private void installLocalX5(int version, String path) {
        String abiError = x5AbiError(path);
        if (abiError != null) {
            localX5Failed(abiError);
            return;
        }
        x5Running = true;
        x5LocalInstalling = true;
        x5LastInstallCode = 0;
        showX5Progress("正在本地安装内核（版本 " + version + "）…");
        handler.removeCallbacks(x5Timeout);
        handler.postDelayed(x5Timeout, 90_000L);
        setX5Listener();
        try {
            com.tencent.smtt.sdk.QbSdk.installLocalTbsCore(
                    getApplicationContext(), version, path);
        } catch (Throwable t) {
            localX5Failed("本地安装失败：" + t.getMessage());
        }
    }

    /** 文件名已标明 ABI 时提前拦截，避免 64 位进程安装 32 位内核后又提示不匹配。 */
    private String x5AbiError(String path) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || path == null) return null;
        String name = new java.io.File(path).getName().toLowerCase(java.util.Locale.US);
        boolean arm64 = name.contains("arm64");
        boolean arm32 = name.contains("armeabi") || name.contains("arm32");
        if (arm64 == arm32) return null;
        if (android.os.Process.is64Bit() && arm32) {
            return "这是 32 位（armeabi）内核，当前软件运行在 64 位进程；请换用文件名带 arm64-v8a 的内核包";
        }
        if (!android.os.Process.is64Bit() && arm64) {
            return "这是 64 位（arm64-v8a）内核，当前软件运行在 32 位进程；请换用 armeabi 内核包";
        }
        return null;
    }

    private void localX5Failed(String msg) {
        handler.removeCallbacks(x5Timeout);
        x5Running = false;
        x5LocalInstalling = false;
        dismissX5Progress();
        Util.toast(this, msg);
    }

    /** 主动准备 X5：不要 reset，否则会清掉已下载或正在异步安装的内核。 */
    private void prepareX5() {
        int version = x5Version();
        if (version > 0) {
            refreshWebKernel();
            Util.toast(this, "X5 内核已就绪（版本 " + version + "），重新进入直播生效");
            return;
        }
        if (x5Running) {
            Util.toast(this, "X5 正在准备中，请稍候");
            return;
        }
        x5Running = true;
        x5LocalInstalling = false;
        x5LastDownloadCode = 0;
        x5LastInstallCode = 0;
        showX5Progress("正在检测并准备 X5 内核…");
        setX5Listener();
        handler.postDelayed(x5Timeout, 90_000L);
        startX5Init();
    }

    private void setX5Listener() {
        com.tencent.smtt.sdk.QbSdk.setTbsListener(new com.tencent.smtt.sdk.TbsListener() {
            @Override
            public void onDownloadFinish(int code) {
                handler.post(() -> {
                    x5LastDownloadCode = code;
                    updateX5Progress(code < 0
                            ? "腾讯未发起下载（" + code + "），正在检查已有内核…"
                            : "内核下载回调（" + code + "），等待安装…");
                });
            }

            @Override
            public void onInstallFinish(int code) {
                handler.post(() -> {
                    x5LastInstallCode = code;
                    updateX5Progress("内核安装回调（" + code + "），正在加载验证…");
                    if (x5LocalInstalling) {
                        x5LocalInstalling = false;
                        startX5Init();
                    }
                });
            }

            @Override
            public void onDownloadProgress(int percent) {
                handler.post(() -> updateX5Progress("正在下载 X5 内核：" + percent + "%"));
            }
        });
    }

    private void startX5Init() {
        try {
            com.tencent.smtt.sdk.QbSdk.setDownloadWithoutWifi(true);
            com.tencent.smtt.sdk.QbSdk.initX5Environment(getApplicationContext(),
                    new com.tencent.smtt.sdk.QbSdk.PreInitCallback() {
                        @Override
                        public void onCoreInitFinished() {
                            handler.post(() -> updateX5Progress("内核初始化完成，正在验证可用性…"));
                        }

                        @Override
                        public void onViewInitFinished(boolean isX5) {
                            handler.post(() -> finishX5(isX5, null));
                        }
                    });
        } catch (Throwable t) {
            finishX5(false, "X5 环境异常：" + t.getMessage());
        }
    }

    private void showX5Diagnostic() {
        new AlertDialog.Builder(this)
                .setTitle("X5 状态诊断")
                .setMessage(x5Diagnostic())
                .setPositiveButton("知道了", null)
                .show();
    }

    /** “已下载”与“可加载”是两件事，诊断必须分别展示，不能只看 getTbsVersion。 */
    private String x5Diagnostic() {
        android.content.Context c = getApplicationContext();
        boolean canLoad = false;
        int installed = 0;
        int sdk = 0;
        int downloadCode = 0;
        int savedCode = 0;
        String loadHelp = "";
        try {
            canLoad = com.tencent.smtt.sdk.QbSdk.canLoadX5(c);
        } catch (Throwable ignored) {
        }
        try {
            installed = com.tencent.smtt.sdk.QbSdk.getTbsVersion(c);
            sdk = com.tencent.smtt.sdk.QbSdk.getTbsSdkVersion();
            loadHelp = com.tencent.smtt.sdk.QbSdk.getX5CoreLoadHelp(c);
        } catch (Throwable t) {
            if (loadHelp.isEmpty()) loadHelp = String.valueOf(t.getMessage());
        }
        try {
            com.tencent.smtt.sdk.TbsDownloadConfig config =
                    com.tencent.smtt.sdk.TbsDownloadConfig.getInstance(c);
            downloadCode = config.getCurrentDownloadInterruptCode();
            savedCode = config.getDownloadInterruptCode();
        } catch (Throwable ignored) {
        }

        StringBuilder sb = new StringBuilder();
        sb.append("能否加载 X5：").append(canLoad ? "能" : "不能")
                .append("\n腾讯登记的内核版本：").append(installed > 0 ? installed : "无")
                .append("\nTBS SDK：").append(sdk)
                .append("\n当前进程：");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            sb.append(android.os.Process.is64Bit() ? "64 位" : "32 位");
        } else {
            sb.append("未识别");
        }
        sb.append("\n本次下载 / 安装回调：")
                .append(x5LastDownloadCode).append(" / ").append(x5LastInstallCode)
                .append("\n腾讯下载中断码：").append(downloadCode)
                .append("（记录值 ").append(savedCode).append("）");
        if (!TextUtils.isEmpty(loadHelp)) sb.append("\n\n腾讯加载诊断：\n").append(loadHelp);
        if (installed > 0 && !canLoad) {
            sb.append("\n\n结论：已有内核登记但加载失败。腾讯“无需下载”只表示登记版本不低于下载版本，")
                    .append("不代表这个内核与当前进程 ABI 匹配或能够正常加载。");
        }
        return sb.toString();
    }

    private void showX5Progress(String msg) {
        dismissX5Progress();
        x5Dialog = new AlertDialog.Builder(this)
                .setTitle("网页内核")
                .setMessage(msg)
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> {
                    x5Running = false;
                    x5LocalInstalling = false;
                    handler.removeCallbacks(x5Timeout);
                })
                .create();
        x5Dialog.show();
    }

    private void updateX5Progress(String msg) {
        if (x5Dialog != null && x5Dialog.isShowing()) x5Dialog.setMessage(msg);
    }

    private void dismissX5Progress() {
        if (x5Dialog == null) return;
        try {
            x5Dialog.dismiss();
        } catch (Throwable ignored) {
        }
        x5Dialog = null;
    }

    /** 结束准备：成功提示版本，失败展示腾讯 SDK 的真实加载与下载状态。 */
    private void finishX5(boolean ok, String detail) {
        handler.removeCallbacks(x5Timeout);
        if (!x5Running) return;
        x5Running = false;
        x5LocalInstalling = false;
        dismissX5Progress();
        refreshWebKernel();
        if (ok) {
            int v = x5Version();
            Util.toast(this, "X5 内核已就绪" + (v > 0 ? "（版本 " + v + "）" : "") + "，重新进入直播生效");
            return;
        }
        String message = (TextUtils.isEmpty(detail) ? "" : detail + "\n\n") + x5Diagnostic();
        new AlertDialog.Builder(this)
                .setTitle("X5 内核未就绪")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    /** 打开系统 WebView 的应用详情页；电视常阉割该页面，逐级退回系统设置首页。 */
    private void openWebViewSettings() {
        List<String> pkgs = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                PackageInfo pi = android.webkit.WebView.getCurrentWebViewPackage();
                if (pi != null) pkgs.add(pi.packageName);
            } catch (Throwable ignored) {
            }
        }
        for (String pkg : new String[]{"com.android.webview", "com.google.android.webview",
                "com.android.chrome"}) {
            if (!pkgs.contains(pkg)) pkgs.add(pkg);
        }
        for (String pkg : pkgs) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + pkg)));
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        } catch (Throwable t) {
            Util.toast(this, "此电视没有可打开的应用详情页，请在电视的应用管理里更新 WebView");
        }
    }

    private void bindBackgroundPanel() {
        backgroundPreview = findViewById(R.id.homeBackgroundPreview);
        backgroundStyleChips = findViewById(R.id.backgroundStyleChips);
        tvBackgroundAlpha = findViewById(R.id.tvBackgroundAlpha);
        for (int i = 0; i < HomeBackground.count(); i++) {
            final int style = i;
            TextView chip = new TextView(this);
            chip.setText(HomeBackground.label(i));
            chip.setTextSize(12);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setClickable(true);
            chip.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                Prefs.setHomeBackgroundStyle(this, style);
                refreshBackgroundStyles();
                HomeBackground.apply(this, backgroundPreview);
                // 选中自定义时打开远程 / 本地设置，再次点击可继续修改
                if (style == HomeBackground.STYLE_CUSTOM) showCustomBackgroundDialog();
            });
            backgroundStyleChips.addView(chip);
            backgroundStyleViews.add(chip);
        }

        SeekBar alpha = findViewById(R.id.backgroundAlpha);
        alpha.setProgress(Prefs.homeBackgroundAlpha(this));
        updateBackgroundAlpha(alpha.getProgress());
        alpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                Prefs.setHomeBackgroundAlpha(SettingsActivity.this, progress);
                updateBackgroundAlpha(progress);
                HomeBackground.apply(SettingsActivity.this, backgroundPreview);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        refreshBackgroundStyles();
        HomeBackground.apply(this, backgroundPreview);
    }

    private void refreshBackgroundStyles() {
        int selected = Prefs.homeBackgroundStyle(this);
        for (int i = 0; i < backgroundStyleViews.size(); i++) {
            TextView chip = backgroundStyleViews.get(i);
            if (i == selected) {
                chip.setBackgroundResource(R.drawable.bg_chip_selected);
                chip.setTextColor(Color.BLACK);
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip);
                chip.setTextColor(ContextCompat.getColor(this, R.color.text));
            }
        }
    }

    private void updateBackgroundAlpha(int alpha) {
        if (tvBackgroundAlpha != null) tvBackgroundAlpha.setText(alpha + "%");
    }

    /** 自定义启动页背景：远程图片地址（可扫码粘贴）或本地图片导入。 */
    private void showCustomBackgroundDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(Prefs.homeBackgroundCustomUrl(this));
        input.setHint("图片 / 视频地址（http/https），或点「本地」导入");
        input.setTextColor(ContextCompat.getColor(this, R.color.text));
        input.setHintTextColor(ContextCompat.getColor(this, R.color.text_faint));
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));

        // 电视上长地址不好敲，保留扫码回填
        Button scan = new Button(this);
        scan.setText("扫码");
        scan.setTextSize(13);
        scan.setAllCaps(false);
        scan.setTextColor(ContextCompat.getColor(this, R.color.text));
        scan.setBackgroundResource(R.drawable.bg_btn);
        scan.setOnClickListener(v -> PhoneInput.show(this, "扫码填写背景地址",
                "手机扫码后粘贴图片 / 视频地址", input.getText().toString().trim(),
                text -> input.setText(text.trim())));

        Button local = new Button(this);
        local.setText("本地");
        local.setTextSize(13);
        local.setAllCaps(false);
        local.setTextColor(ContextCompat.getColor(this, R.color.text));
        local.setBackgroundResource(R.drawable.bg_btn);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1f));
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        scanLp.setMarginStart(dp(8));
        row.addView(scan, scanLp);
        LinearLayout.LayoutParams localLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        localLp.setMarginStart(dp(8));
        row.addView(local, localLp);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        box.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("自定义启动页背景")
                .setMessage("远程：填图片或视频网址，可用「扫码」在手机上粘贴；"
                        + "本地：从手机 / U 盘选图片或视频，导入后可长期使用。")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> saveCustomBackground(input.getText().toString()))
                .setNegativeButton("取消", null)
                .setNeutralButton("清除自定义", (d, w) -> clearCustomBackground())
                .create();
        local.setOnClickListener(v -> {
            dialog.dismiss();
            pickLocal(REQ_LOCAL_BG);
        });
        dialog.show();
    }

    private void saveCustomBackground(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty()) {
            Util.toast(this, "请填写图片 / 视频地址，或点「本地」导入");
            return;
        }
        if (!url.startsWith("http") && !LocalConfig.isLocal(url)) {
            Util.toast(this, "背景地址需以 http/https 开头");
            return;
        }
        Prefs.setHomeBackgroundCustomUrl(this, url);
        Prefs.setHomeBackgroundStyle(this, HomeBackground.STYLE_CUSTOM);
        refreshBackgroundStyles();
        HomeBackground.apply(this, backgroundPreview);
        Util.toast(this, "已应用自定义背景，返回首页生效");
    }

    private void clearCustomBackground() {
        Prefs.setHomeBackgroundCustomUrl(this, "");
        Prefs.setHomeBackgroundStyle(this, 0);
        refreshBackgroundStyles();
        HomeBackground.apply(this, backgroundPreview);
        Util.toast(this, "已清除自定义背景，恢复深空蓝");
    }

    /** GitHub 镜像源面板：测速、手动检查更新、主页、二维码、自动更新开关。 */
    private void bindUpdatePanel() {
        mirrorChips = findViewById(R.id.mirrorChips);
        tvSpeedTestResult = findViewById(R.id.tvSpeedTestResult);
        tvAutoUpdate = findViewById(R.id.tvAutoUpdate);
        buildMirrorChips();
        refreshMirrorHighlight();
        refreshAutoUpdate();

        int best = Prefs.bestMirrorLine(this);
        if (best >= 0) {
            tvSpeedTestResult.setText("上次最快：" + GhMirrors.LINES[best].name);
        } else if (best == -1) {
            tvSpeedTestResult.setText("上次最快：直连");
        }

        Button btnSpeed = findViewById(R.id.btnSpeedTest);
        btnSpeed.setOnClickListener(v -> runSpeedTest());
        findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> AppUpdate.check(this, true));
        bindQrButtons();

        tvAutoUpdate.setOnClickListener(v -> {
            Prefs.setAutoUpdate(this, !Prefs.autoUpdate(this));
            refreshAutoUpdate();
            Util.toast(this, Prefs.autoUpdate(this)
                    ? "已开启启动自动检查更新" : "已关闭自动检查更新");
        });
    }

    private void buildMirrorChips() {
        if (mirrorChips == null) return;
        mirrorChips.removeAllViews();
        chipViews.clear();
        String[] names = GhMirrors.names();
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(names[i]);
            chip.setTextColor(ContextCompat.getColor(this, R.color.text));
            chip.setTextSize(12);
            chip.setGravity(Gravity.CENTER);
            int pad = dp(9);
            chip.setPadding(pad, dp(6), pad, dp(6));
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setClickable(true);
            chip.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(8));
            chip.setLayoutParams(lp);
            chip.setTag(idx);
            chip.setOnClickListener(v -> selectMirror(idx));
            mirrorChips.addView(chip);
            chipViews.add(chip);
        }
    }

    /** 点选某条线路作为优先线路（前缀线路还会用于查询/下载）。 */
    private void selectMirror(int idx) {
        GhMirrors.Line line = GhMirrors.LINES[idx];
        if (line.isPrefix()) Prefs.setBestMirrorPrefix(this, idx);
        Prefs.setBestMirrorLine(this, idx);
        refreshMirrorHighlight();
        tvSpeedTestResult.setText("已选择：" + line.name
                + (line.isPrefix() ? "（查询/下载优先）" : "（仅 raw 加速）"));
    }

    private void refreshMirrorHighlight() {
        int best = Prefs.bestMirrorLine(this);
        for (TextView chip : chipViews) {
            Object tag = chip.getTag();
            int idx = tag instanceof Integer ? (Integer) tag : -2;
            if (idx == best) {
                chip.setBackgroundResource(R.drawable.bg_chip_selected);
                chip.setTextColor(Color.BLACK);
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip);
                chip.setTextColor(ContextCompat.getColor(this, R.color.text));
            }
        }
    }

    private void refreshAutoUpdate() {
        if (tvAutoUpdate == null) return;
        tvAutoUpdate.setText(Prefs.autoUpdate(this)
                ? R.string.auto_update_on : R.string.auto_update_off);
    }

    private void runSpeedTest() {
        if (speedTesting) return;
        speedTesting = true;
        Button btn = findViewById(R.id.btnSpeedTest);
        btn.setText("测速中…");
        btn.setEnabled(false);
        tvSpeedTestResult.setText("正在并发测速所有线路…");
        GhMirrors.speedTest(this, (text, bestIdx) -> {
            speedTesting = false;
            btn.setText(R.string.auto_speed_test);
            btn.setEnabled(true);
            tvSpeedTestResult.setText(text);
            refreshMirrorHighlight();
            Util.toast(SettingsActivity.this, text);
        });
    }

    /** 设置页只放软件下载二维码名称，点击后再弹出大图，节省整页空间。 */
    private void bindQrButtons() {
        View repo = findViewById(R.id.btnGithubQr);
        if (repo != null) repo.setOnClickListener(v ->
                showQrDialog(getString(R.string.github_qr_label), PhoneInput.qr(REPO_QR_URL, 640)));
    }

    private void showQrDialog(String title, Bitmap bmp) {
        ImageView iv = new ImageView(this);
        int side = Math.min(dp(420),
                (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
        iv.setLayoutParams(new LinearLayout.LayoutParams(side, side));
        iv.setBackgroundColor(Color.WHITE);
        iv.setPadding(dp(10), dp(10), dp(10), dp(10));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (bmp != null) iv.setImageBitmap(bmp);
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        box.addView(iv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 启动默认接口：进入直播 / 点播时默认打开哪一个，未设置时沿用内置默认。 */
    private void bindDefaultPanel() {
        tvDefaultLive = findViewById(R.id.tvDefaultLive);
        tvDefaultVod = findViewById(R.id.tvDefaultVod);
        refreshDefaultLive();
        refreshDefaultVod();
        if (tvDefaultLive != null) tvDefaultLive.setOnClickListener(v -> chooseDefaultLive());
        if (tvDefaultVod != null) tvDefaultVod.setOnClickListener(v -> chooseDefaultVod());
    }

    private void refreshDefaultLive() {
        if (tvDefaultLive == null) return;
        String url = Prefs.defaultLiveSource(this);
        if (url.isEmpty()) {
            tvDefaultLive.setText("未设置（配置文件里的第一个直播源）");
            return;
        }
        String mode = Prefs.defaultLiveMode(this);
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) {
            tvDefaultLive.setText(LiveRepository.sourceLabel(this, mode, 0));
            return;
        }
        List<String> list = Prefs.LIVE_MODE_SCRIPT.equals(mode)
                ? Prefs.liveScripts(this) : Prefs.liveUrls(this);
        int i = list.indexOf(url);
        if (i < 0) {
            tvDefaultLive.setText("未设置（配置文件里的第一个直播源）");
            return;
        }
        tvDefaultLive.setText(LiveRepository.sourceLabel(this, mode, i));
    }

    private void refreshDefaultVod() {
        if (tvDefaultVod == null) return;
        final String url = Prefs.defaultVodLine(this);
        if (url.isEmpty()) {
            tvDefaultVod.setText("未设置（跟随上次）");
            return;
        }
        String name = lineName(VodCatalog.peekLines(this), url);
        tvDefaultVod.setText(name == null ? "自定义线路" : name);
        if (name == null) {
            // 线路还没读出来：后台读一次，拿到名称后再刷新
            VodCatalog.loadLines(this, false, (result, error) -> runOnUiThread(() -> {
                String n = lineName(result, url);
                if (tvDefaultVod != null && n != null) tvDefaultVod.setText(n);
            }));
        }
    }

    private static String lineName(List<VodCatalog.Line> lines, String url) {
        if (lines == null || url == null) return null;
        for (VodCatalog.Line l : lines) {
            if (url.equals(l.url)) return l.name;
        }
        return null;
    }

    private void chooseDefaultLive() {
        final List<LiveRepository.SourceRef> refs = LiveRepository.orderedSources(this);
        final List<String> names = new ArrayList<>();
        final List<String> urls = new ArrayList<>();
        final List<String> modes = new ArrayList<>();
        names.add("未设置（配置文件里的第一个直播源）");
        urls.add("");
        modes.add("");
        String current = Prefs.defaultLiveSource(this);
        String currentMode = Prefs.defaultLiveMode(this);
        int checked = 0;
        for (LiveRepository.SourceRef r : refs) {
            if (IptvServer.MODE.equals(r.mode)) continue; // 按需部署源不设为启动默认
            String u = LiveRepository.sourceUrl(this, r.mode, r.index);
            if (u == null || u.isEmpty()) continue;
            names.add(LiveRepository.sourceLabel(this, r.mode, r.index));
            urls.add(u);
            modes.add(r.mode);
            if (!current.isEmpty() && u.equals(current) && r.mode.equals(currentMode)) {
                checked = names.size() - 1;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("启动默认直播接口")
                .setSingleChoiceItems(names.toArray(new String[0]), checked, (d, which) -> {
                    d.dismiss();
                    if (which == 0) {
                        Prefs.setDefaultLiveSource(this, "", "");
                        refreshDefaultLive();
                        Util.toast(this, "进入直播时使用配置文件里的第一个直播源");
                        return;
                    }
                    Prefs.setDefaultLiveSource(this, modes.get(which), urls.get(which));
                    refreshDefaultLive();
                    Util.toast(this, "进入直播时默认打开：" + names.get(which));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void chooseDefaultVod() {
        List<VodCatalog.Line> cached = VodCatalog.peekLines(this);
        if (cached != null && !cached.isEmpty()) {
            showDefaultVodDialog(cached);
            return;
        }
        Util.toast(this, "正在读取点播线路，请稍候…");
        VodCatalog.loadLines(this, false, (result, error) -> runOnUiThread(() -> {
            if (result == null || result.isEmpty()) {
                Util.toast(this, error == null ? "没有可用的点播线路" : error);
                return;
            }
            showDefaultVodDialog(result);
        }));
    }

    private void showDefaultVodDialog(List<VodCatalog.Line> lines) {
        final List<VodCatalog.Line> list = lines;
        final List<String> names = new ArrayList<>();
        names.add("未设置（跟随上次）");
        for (VodCatalog.Line l : list) names.add(l.name + (l.web ? "（网页）" : ""));
        String current = Prefs.defaultVodLine(this);
        int checked = 0;
        if (!current.isEmpty()) {
            for (int i = 0; i < list.size(); i++) {
                if (current.equals(list.get(i).url)) {
                    checked = i + 1;
                    break;
                }
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("启动默认点播接口")
                .setSingleChoiceItems(names.toArray(new String[0]), checked, (d, which) -> {
                    d.dismiss();
                    if (which == 0) {
                        Prefs.setDefaultVodLine(this, "");
                        refreshDefaultVod();
                        Util.toast(this, "进入点播时使用配置文件里的第一个点播接口");
                        return;
                    }
                    VodCatalog.Line l = list.get(which - 1);
                    Prefs.setDefaultVodLine(this, l.url);
                    refreshDefaultVod();
                    Util.toast(this, "进入点播时默认打开：" + l.name);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void fill() {
        // 输入框只用于“新增”，已有接口在下面的列表里单独删除
        etLive.setText("");
        etVod.setText("");
        buildCustomList();
    }

    /** 渲染已添加的接口，每条都可单独删除；内置源不在列表中，也不会被删除。 */
    private void buildCustomList() {
        if (listCustom == null) return;
        listCustom.removeAllViews();
        int count = 0;
        String live = Prefs.customLiveUrl(this);
        if (!live.isEmpty()) {
            addRow("直播接口", Prefs.SLOT_LIVE, Prefs.sourceName(this, Prefs.SLOT_LIVE, live), live,
                    () -> Prefs.removeLiveUrl(this, live));
            count++;
        }
        for (String v : Prefs.extraLives(this)) {
            final String item = v;
            addRow("直播接口", Prefs.SLOT_LIVE, Prefs.sourceName(this, Prefs.SLOT_LIVE, item), item,
                    () -> Prefs.removeLiveUrl(this, item));
            count++;
        }
        String liveScript = Prefs.customLiveScript(this);
        if (!liveScript.isEmpty()) {
            addRow("直播脚本", Prefs.SLOT_LIVE_SCRIPT,
                    Prefs.sourceName(this, Prefs.SLOT_LIVE_SCRIPT, liveScript), liveScript,
                    () -> Prefs.removeLiveScript(this, liveScript));
            count++;
        }
        for (String v : Prefs.extraLiveScripts(this)) {
            final String item = v;
            addRow("直播脚本", Prefs.SLOT_LIVE_SCRIPT,
                    Prefs.sourceName(this, Prefs.SLOT_LIVE_SCRIPT, item), item,
                    () -> Prefs.removeLiveScript(this, item));
            count++;
        }
        String vod = Prefs.customVodUrl(this);
        if (!vod.isEmpty()) {
            addRow("点播接口", Prefs.SLOT_VOD, Prefs.sourceName(this, Prefs.SLOT_VOD, vod), vod,
                    () -> Prefs.removeVodUrl(this, vod));
            count++;
        }
        for (String v : Prefs.extraVods(this)) {
            final String item = v;
            addRow("点播接口", Prefs.SLOT_VOD, Prefs.sourceName(this, Prefs.SLOT_VOD, item), item,
                    () -> Prefs.removeVodUrl(this, item));
            count++;
        }
        String vodScript = Prefs.customVodScript(this);
        if (!vodScript.isEmpty()) {
            addRow("点播脚本", Prefs.SLOT_VOD_SCRIPT,
                    Prefs.sourceName(this, Prefs.SLOT_VOD_SCRIPT, vodScript), vodScript,
                    () -> Prefs.removeVodScript(this, vodScript));
            count++;
        }
        for (String v : Prefs.extraVodScripts(this)) {
            final String item = v;
            addRow("点播脚本", Prefs.SLOT_VOD_SCRIPT,
                    Prefs.sourceName(this, Prefs.SLOT_VOD_SCRIPT, item), item,
                    () -> Prefs.removeVodScript(this, item));
            count++;
        }
        if (count == 0) {
            TextView empty = new TextView(this);
            empty.setText("当前仅使用内置源");
            empty.setTextColor(ContextCompat.getColor(this, R.color.text_faint));
            empty.setTextSize(12);
            empty.setPadding(0, dp(8), 0, dp(8));
            listCustom.addView(empty);
        }
    }

    private void addRow(String type, String slot, String name, String url, Runnable deleteAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView label = new TextView(this);
        String text = (name == null || name.isEmpty()) ? (type + "  " + url)
                : (type + "  " + name + "  ·  " + url);
        label.setText(text);
        label.setTextColor(ContextCompat.getColor(this, R.color.text_dim));
        label.setTextSize(12);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        label.setLayoutParams(lp);
        row.addView(label);

        // 自定义接口名：网页直播、普通接口、脚本都能改名，名称会显示在直播源/线路列表里
        TextView rename = new TextView(this);
        rename.setText("改名");
        rename.setTextColor(ContextCompat.getColor(this, R.color.text));
        rename.setTextSize(12);
        rename.setGravity(Gravity.CENTER);
        rename.setPadding(dp(12), dp(6), dp(12), dp(6));
        rename.setBackgroundResource(R.drawable.bg_chip);
        rename.setClickable(true);
        rename.setFocusable(true);
        rename.setOnClickListener(v -> showRenameDialog(type, slot, name, url));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMarginStart(dp(10));
        rename.setLayoutParams(rlp);
        row.addView(rename);

        TextView del = new TextView(this);
        del.setText("删除");
        del.setTextColor(ContextCompat.getColor(this, R.color.text));
        del.setTextSize(12);
        del.setGravity(Gravity.CENTER);
        del.setPadding(dp(12), dp(6), dp(12), dp(6));
        del.setBackgroundResource(R.drawable.bg_chip);
        del.setClickable(true);
        del.setFocusable(true);
        del.setOnClickListener(v -> {
            deleteAction.run();
            buildCustomList();
            invalidateSources();
            Util.toast(this, "已删除，返回直播/点播后生效");
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMarginStart(dp(10));
        del.setLayoutParams(dlp);
        row.addView(del);

        listCustom.addView(row);
    }

    private void showRenameDialog(String type, String slot, String name, String url) {
        final EditText input = new EditText(this);
        input.setText(name == null ? "" : name);
        input.setHint("接口名称，留空恢复默认");
        input.setSingleLine(true);
        input.setPadding(dp(20), dp(12), dp(20), dp(12));
        new AlertDialog.Builder(this)
                .setTitle("重命名 · " + type)
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    Prefs.setSourceName(this, slot, url, input.getText().toString());
                    buildCustomList();
                    invalidateSources();
                    Util.toast(this, "名称已保存，返回直播/点播后生效");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void saveAndAdd() {
        String liveRaw = etLive.getText().toString().trim();
        String vodRaw = etVod.getText().toString().trim();
        if (liveRaw.isEmpty() && vodRaw.isEmpty()) {
            Util.toast(this, "输入框为空，没有新增接口");
            return;
        }
        // 支持“名称|地址”一次填入：名称会显示在直播源 / 点播线路列表
        String[] live = splitNamed(liveRaw);
        String[] vod = splitNamed(vodRaw);
        if (!live[1].isEmpty() && !live[1].startsWith("http") && !LocalConfig.isLocal(live[1])) {
            Util.toast(this, "直播接口需要以 http 开头，或点「本地」选择文件");
            return;
        }
        if (!vod[1].isEmpty() && !vod[1].startsWith("http") && !LocalConfig.isLocal(vod[1])) {
            Util.toast(this, "点播接口需要以 http 开头，或点「本地」选择文件");
            return;
        }
        StringBuilder tip = new StringBuilder();
        if (!live[1].isEmpty()) {
            addByType(true, live[1], live[0]);
            tip.append("直播 ").append(slotLabel(true, live[1]));
        }
        if (!vod[1].isEmpty()) {
            if (tip.length() > 0) tip.append("；");
            addByType(false, vod[1], vod[0]);
            tip.append("点播 ").append(slotLabel(false, vod[1]));
        }
        etLive.setText("");
        etVod.setText("");
        VodCatalog.clear(this);
        PySpider.clear();
        buildCustomList();
        Util.toast(this, "已添加（" + tip + "），返回直播/点播后生效");
    }

    /** 拆分“名称|地址”（英文 | 或中文 ｜）；没有名称时返回空名称。 */
    private static String[] splitNamed(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return new String[]{"", ""};
        int a = s.indexOf('|');
        int b = s.indexOf('｜');
        int sep = a < 0 ? b : (b < 0 ? a : Math.min(a, b));
        if (sep > 0) {
            String name = s.substring(0, sep).trim();
            String url = s.substring(sep + 1).trim();
            boolean leftIsAddress = name.startsWith("http") || LocalConfig.isLocal(name);
            // 播放地址自己的 |User-Agent=... 不是“名称|地址”分隔符。
            if (!leftIsAddress && !url.isEmpty()) return new String[]{name, url};
        }
        return new String[]{"", s};
    }

    /**
     * 按地址判断是普通接口还是脚本，再分别落到对应列表：
     * .py / .js 一律按脚本；其余按普通接口。
     */
    private static String slotOf(boolean live, String url) {
        String low = Players.parse(url).url.toLowerCase();
        int cut = low.indexOf('?');
        if (cut > 0) low = low.substring(0, cut);
        if (low.endsWith(".py") || low.endsWith(".js")) {
            return live ? "live_script" : "vod_script";
        }
        return live ? "live" : "vod";
    }

    private static String slotLabel(boolean live, String url) {
        String slot = slotOf(live, url);
        if ("live_script".equals(slot) || "vod_script".equals(slot)) return "脚本";
        return "接口";
    }

    private void addByType(boolean live, String url, String name) {
        String slot = slotOf(live, url);
        switch (slot) {
            case "live_script":
                Prefs.addLiveScript(this, url);
                break;
            case "vod_script":
                Prefs.addVodScript(this, url);
                break;
            case "vod":
                Prefs.addVodUrl(this, url);
                break;
            default:
                Prefs.addLiveUrl(this, url);
                break;
        }
        if (name != null && !name.isEmpty()) Prefs.setSourceName(this, slot, url, name);
    }

    /** 选择本地接口文件：导入到私有目录后，把 file:// 地址填进对应输入框。 */
    private void pickLocal(int req) {
        // 电视盒子普遍没有系统文件选择器（点了只弹“无文件管理器”），改用自带浏览界面
        if (!isTvDevice()) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            try {
                startActivityForResult(i, req);
                return;
            } catch (Exception e) {
                try {
                    Intent g = new Intent(Intent.ACTION_GET_CONTENT);
                    g.addCategory(Intent.CATEGORY_OPENABLE);
                    g.setType("*/*");
                    startActivityForResult(g, req);
                    return;
                } catch (Exception ignored) {
                }
            }
        }
        showLocalPicker(req);
    }

    private boolean isTvDevice() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || (getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)
                == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    /** 自带文件浏览：先取存储读取权限，再让用户在电视遥控器上逐个目录点进去选文件。 */
    private void showLocalPicker(int req) {
        pendingPickReq = req;
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO}, REQ_PICK_PERM);
                return;
            }
        } else if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PICK_PERM);
            return;
        }
        List<File> roots = storageRoots();
        if (roots.size() == 1) {
            browseDir(roots.get(0), req);
            return;
        }
        String[] names = new String[roots.size()];
        for (int i = 0; i < roots.size(); i++) names[i] = roots.get(i).getAbsolutePath();
        new AlertDialog.Builder(this)
                .setTitle("选择存储位置")
                .setItems(names, (d, which) -> browseDir(roots.get(which), req))
                .setNegativeButton("取消", null)
                .show();
    }

    private List<File> storageRoots() {
        List<File> roots = new ArrayList<>();
        File inner = Environment.getExternalStorageDirectory();
        if (inner != null && inner.isDirectory()) roots.add(inner);
        File[] vols = new File("/storage").listFiles();
        if (vols != null) {
            for (File v : vols) {
                String name = v.getName();
                if ("emulated".equals(name) || "self".equals(name)) continue;
                if (v.isDirectory() && !roots.contains(v)) roots.add(v);
            }
        }
        return roots;
    }

    /** 目录浏览弹窗：目录继续进入，文件交给 onActivityResult 里原有的导入流程。 */
    private void browseDir(File dir, int req) {
        File[] raw = dir.listFiles();
        List<File> dirs = new ArrayList<>();
        List<File> files = new ArrayList<>();
        if (raw != null) {
            for (File f : raw) {
                if (f.isHidden()) continue;
                if (f.isDirectory()) dirs.add(f);
                else if (f.isFile() && f.canRead() && f.length() > 0) files.add(f);
            }
        }
        Collections.sort(dirs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        Collections.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        final List<File> targets = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        File parent = dir.getParentFile();
        if (parent != null) {
            targets.add(parent);
            labels.add("⬆ 上级目录");
        }
        for (File d : dirs) {
            targets.add(d);
            labels.add("[文件夹] " + d.getName());
        }
        for (File f : files) {
            targets.add(f);
            labels.add(f.getName() + "   " + (f.length() / 1024 + "KB"));
        }

        String title = dir.getAbsolutePath();
        if (title.length() > 40) title = "…" + title.substring(title.length() - 39);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(title)
                .setNegativeButton("取消", null);
        if (targets.isEmpty()) {
            b.setMessage("这个目录里没有可读取的文件");
        } else {
            b.setItems(labels.toArray(new CharSequence[0]), (d, which) -> {
                File f = targets.get(which);
                if (f.isDirectory()) {
                    browseDir(f, req);
                } else {
                    Intent data = new Intent();
                    data.setData(Uri.fromFile(f));
                    onActivityResult(req, RESULT_OK, data);
                }
            });
        }
        b.show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PICK_PERM) return;
        boolean granted = results.length > 0;
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) granted = false;
        }
        if (!granted) {
            Util.toast(this, "未授予存储权限，可在系统设置里开启后重试");
            return;
        }
        showLocalPicker(pendingPickReq);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        // 启动页背景：本地图片 / 视频导入后直接应用
        if (requestCode == REQ_LOCAL_BG) {
            final Uri bgUri = data.getData();
            final boolean isVideo = HomeBackground.isVideoName(LocalConfig.displayName(this, bgUri));
            new Thread(() -> {
                try {
                    long max = isVideo ? LocalConfig.MAX_MEDIA : 8L * 1024 * 1024;
                    String url = LocalConfig.importFrom(this, bgUri, "home", max);
                    runOnUiThread(() -> {
                        Prefs.setHomeBackgroundCustomUrl(this, url);
                        Prefs.setHomeBackgroundStyle(this, HomeBackground.STYLE_CUSTOM);
                        refreshBackgroundStyles();
                        HomeBackground.apply(this, backgroundPreview);
                        Util.toast(this, isVideo ? "已导入本地视频背景，返回首页生效"
                                : "已导入本地图片背景，返回首页生效");
                    });
                } catch (Exception e) {
                    String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    runOnUiThread(() -> Util.toast(this, "导入失败：" + msg));
                }
            }, "local-bg").start();
            return;
        }
        final EditText target;
        final String slot;
        final boolean live;
        switch (requestCode) {
            case REQ_LOCAL_LIVE:
                target = etLive;
                slot = "live";
                live = true;
                break;
            case REQ_LOCAL_VOD:
                target = etVod;
                slot = "vod";
                live = false;
                break;
            default:
                return;
        }
        Uri uri = data.getData();
        String name = LocalConfig.displayName(this, uri).toLowerCase();
        // 某些文件提供方拿不到文件名，此时放行，由解析层按内容识别（脚本除外）
        boolean unknownName = !name.contains(".");
        boolean ok;
        if (live) {
            ok = name.endsWith(".m3u") || name.endsWith(".m3u8") || name.endsWith(".txt")
                    || name.endsWith(".json") || name.endsWith(".js") || name.endsWith(".py")
                    || unknownName;
        } else {
            ok = name.endsWith(".json") || name.endsWith(".txt") || name.endsWith(".py")
                    || name.endsWith(".js") || unknownName;
        }
        if (!ok) {
            Util.toast(this, live ? "直播接口支持 m3u/txt/json/js/py 文件"
                    : "点播接口支持 json/txt/js/py 文件");
            return;
        }
        new Thread(() -> {
            try {
                String url = LocalConfig.importFrom(this, uri, slot);
                runOnUiThread(() -> {
                    target.setText(url);
                    target.setSelection(target.getText().length());
                    Util.toast(this, "已导入本地文件，点「保存」后追加");
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> Util.toast(this, "导入失败：" + msg));
            }
        }, "local-config").start();
    }

    /**
     * 手机扫码录入接口：手机上可同时填名称与地址，每次提交都会“新增”一个独立接口，
     * 不会覆盖之前添加的接口（可以连续提交多个）。
     */
    private void scanSource(final String kind, String title, String hint) {
        PhoneInput.showNamed(this, title, hint, (name, text) -> {
            if (text == null || text.trim().isEmpty()) return;
            addSourceFromPhone(kind, text.trim(), name == null ? "" : name.trim());
        });
    }

    private void addSourceFromPhone(String kind, String url, String name) {
        if (!validSource(kind, url)) return;
        if (isBuiltin(url)) {
            Util.toast(this, "该地址已经是内置接口，无需重复添加");
            return;
        }
        addByType(SOURCE_LIVE.equals(kind), url, name);
        invalidateSources();
        buildCustomList();
        Util.toast(this, "已添加接口：" + (name.isEmpty() ? url : name) + "，返回直播/点播后生效");
    }

    private boolean isBuiltin(String url) {
        return url.equals(Prefs.DEFAULT_LIVE) || url.equals(Prefs.DEFAULT_LIVE_SCRIPT)
                || url.equals(Prefs.DEFAULT_VOD) || url.equals(Prefs.DEFAULT_VOD_SCRIPT);
    }

    /** 只做最基础的可达性校验，脚本/接口类型交给 slotOf 判断。 */
    private boolean validSource(String kind, String url) {
        String low = url.toLowerCase();
        boolean local = LocalConfig.isLocal(low);
        if (!low.startsWith("http") && !local) {
            Util.toast(this, SOURCE_LIVE.equals(kind)
                    ? "直播接口需要以 http 开头" : "点播接口需要以 http 开头");
            return false;
        }
        return true;
    }

    public void onBackClick(View v) {
        finish();
    }
}
