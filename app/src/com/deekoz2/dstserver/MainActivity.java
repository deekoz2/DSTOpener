package com.deekoz2.dstserver;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 饥荒开服器（DSTOpener）—— 内置 proot/qemu 容器，完全独立运行。
 *
 * ① 初始化：下载 Ubuntu amd64 rootfs + 兼容库 + DST 专用服务器（DepotDownloader 匿名下载）
 * ② 启动/③ 停止：qemu-x86_64 拉起 64 位专用服务器（bin64），前台服务托管
 * 反馈问题：一键提交 GitHub Issue
 */
public class MainActivity extends Activity {

    static final String ISSUES_URL = "https://github.com/deekoz2/DSTOpener/issues/new";

    // rootfs: Ubuntu 22.04.5 base amd64（约 30MB）
    static final String[] ROOTFS_URLS = {
            "https://mirrors.aliyun.com/ubuntu-cdimage/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-amd64.tar.gz",
            "https://mirrors.huaweicloud.com/ubuntu-cdimage/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-amd64.tar.gz",
            "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-amd64.tar.gz",
            "https://mirrors.bfsu.edu.cn/ubuntu-cdimage/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-amd64.tar.gz",
            "https://cdimage.ubuntu.com/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-amd64.tar.gz",
    };
    static final long ROOTFS_SIZE = 29832285L;

    Handler ui;
    TextView containerStatus;
    TextView serverStatus;
    Button btnInit;
    Button btnStart;
    TextView logView;
    ScrollView logScroll;
    final List<String> history = new ArrayList<String>();
    volatile boolean initBusy;

    File baseDir;
    File binDir;
    File dlDir;
    File rootfsDir;
    File gbootDir;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Handler(Looper.getMainLooper());
        baseDir = getDir("dst", MODE_PRIVATE);
        binDir = new File(baseDir, "bin");
        dlDir = new File(baseDir, "dl");
        rootfsDir = new File(baseDir, "rootfs");
        gbootDir = new File(baseDir, "gboot");
        binDir.mkdirs();
        dlDir.mkdirs();
        gbootDir.mkdirs();
        setContentView(buildUi());
        refreshStatus();
        DSTService.ui = serviceListener();
        for (String line : DSTService.logHistory) {
            append(line);
        }
        if (DSTService.proc != null) {
            append("（服务器正在运行中）");
        }
    }

    @Override
    protected void onDestroy() {
        DSTService.ui = null;
        super.onDestroy();
    }

    DSTService.Listener serviceListener() {
        return new DSTService.Listener() {
            @Override public void onServerLog(String line) { append(line); }
            @Override public void onServerExit(int code) {
                append("── 服务器已退出（code=" + code + "）──");
                refreshStatus();
            }
        };
    }

    /* ---------------- 界面 ---------------- */

    View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1220);
        root.setPadding(dp(20), dp(24), dp(20), dp(16));

        root.addView(text("饥荒开服器", 22, 0xFFF8FAFC, Typeface.BOLD));
        root.addView(text("v" + versionOf(getPackageName())
                + " · 内置 qemu 容器 · 无需 Termux", 12, 0xFF94A3B8, Typeface.NORMAL));
        root.addView(gap(14));

        LinearLayout card = card();
        containerStatus = text("容器：检测中…", 14, 0xFFE2E8F0, Typeface.NORMAL);
        serverStatus = text("服务器：未运行", 14, 0xFFE2E8F0, Typeface.NORMAL);
        card.addView(containerStatus);
        card.addView(gap(4));
        card.addView(serverStatus);
        root.addView(card);
        root.addView(gap(12));

        btnInit = button("① 初始化容器与服务器（首次约 5GB）", 0xFF9A3412, new View.OnClickListener() {
            @Override public void onClick(View v) { startInit(); }
        });
        root.addView(btnInit);
        root.addView(gap(10));
        btnStart = button("② 启动服务器（UDP 10999）", 0xFF166534, new View.OnClickListener() {
            @Override public void onClick(View v) { startServer(); }
        });
        root.addView(btnStart);
        root.addView(gap(10));
        root.addView(button("③ 停止服务器", 0xFF7F1D1D, new View.OnClickListener() {
            @Override public void onClick(View v) { DSTService.stopServer(); }
        }));
        root.addView(gap(10));
        root.addView(button("反馈问题（提交 GitHub Issue）", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { feedbackDialog(); }
        }));
        root.addView(gap(10));
        root.addView(button("使用说明", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) { showHelp(); }
        }));

        root.addView(gap(14));
        root.addView(text("运行日志 / 服务器控制台", 13, 0xFFCBD5E1, Typeface.BOLD));
        root.addView(gap(6));
        logScroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextColor(0xFFA7F3D0);
        logView.setText("就绪。\n");
        logScroll.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        logScroll.setLayoutParams(lp);
        root.addView(logScroll);
        return root;
    }

    TextView text(String s, int sp, int color, int style) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.DEFAULT, style);
        return t;
    }

    LinearLayout gap(int h) {
        LinearLayout v = new LinearLayout(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF121B2C);
        bg.setCornerRadius(dp(14));
        c.setBackground(bg);
        return c;
    }

    Button button(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(14);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    int dp(int d) {
        return (int) (d * getResources().getDisplayMetrics().density);
    }

    /* ---------------- 状态 ---------------- */

    boolean isInitialized() {
        return new File(rootfsDir, "usr/lib/x86_64-linux-gnu/libc.so.6").exists()
                && new File(rootfsDir, "opt/dst/bin64/dontstarve_dedicated_server_nullrenderer_x64").exists();
    }

    boolean serverRunning() {
        return DSTService.proc != null;
    }

    void refreshStatus() {
        if (isInitialized()) {
            containerStatus.setText("容器：就绪（rootfs + 专用服务器已安装）");
        } else {
            containerStatus.setText("容器：未初始化（点 ① 开始下载安装）");
        }
        if (serverRunning()) {
            serverStatus.setText("服务器：运行中（UDP 10999）");
        } else {
            serverStatus.setText("服务器：未运行");
        }
    }

    /* ---------------- ① 初始化 ---------------- */

    void startInit() {
        if (initBusy) {
            log("初始化正在进行中，请稍候…");
            return;
        }
        if (serverRunning()) {
            log("✗ 请先停止服务器再初始化");
            return;
        }
        initBusy = true;
        btnInit.setEnabled(false);
        new Thread() {
            @Override
            public void run() {
                try {
                    doInit();
                } catch (final Throwable t) {
                    log("✗ 初始化失败：" + t);
                    log("  可点「反馈问题」把日志发给我们");
                } finally {
                    initBusy = false;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            btnInit.setEnabled(true);
                            refreshStatus();
                        }
                    });
                }
            }
        }.start();
    }

    void doInit() throws Exception {
        log("── 初始化开始 ──");
        copyBinaries();
        log("✓ 内置 qemu / DepotDownloader 就绪");

        // 网络自检（每个探测硬超时 8 秒）
        log("网络自检中…");
        String b = probe("https://www.baidu.com");
        String a = probe("https://mirrors.aliyun.com");
        String g = probe("https://github.com");
        log("百度=" + b + "  阿里云=" + a + "  GitHub=" + g);
        if (!b.equals("200") && !b.equals("301") && !b.equals("302")) {
            log("✗ 设备无法联网：请检查本 APP 的联网权限（家长控制/学生模式）");
            throw new Exception("设备网络受限（百度不通=" + b + "）");
        }

        File rootfsGz = new File(dlDir, "ubuntu-base-amd64.tar.gz");
        download("rootfs", ROOTFS_URLS, ROOTFS_SIZE, rootfsGz);
        log("解压 rootfs（1-2 分钟）…");
        deleteRecur(rootfsDir);
        rootfsDir.mkdirs();
        FileInputStream fis = new FileInputStream(rootfsGz);
        try {
            Untar.extractTarGz(fis, rootfsDir, new Untar.Progress() {
                @Override public void onEntry(int count, String name) {
                    logThrottle("解压中… " + count + " 项");
                }
            });
        } finally {
            fis.close();
        }
        log("✓ rootfs 解压完成");

        // 兼容库覆盖（curl-gnutls/krb5/openssl 等运行时依赖）
        InputStream cs = getAssets().open("bin/compat-amd64.tarpack");
        try {
            Untar.extractTarGz(cs, rootfsDir, null);
        } finally {
            cs.close();
        }
        log("✓ 兼容库就绪");

        // qemu 模拟层自检：用 rootfs 里的 /bin/echo 跑一下（失败不阻断，真实测试在 ②）
        StringBuilder sb = new StringBuilder();
        int rc = runBox64Capture(new String[]{ "bin/echo", "emulation-ok" }, sb);
        String qemuOut = sb.toString().trim();
        if (qemuOut.length() > 0) {
            String[] ls = qemuOut.split("\n");
            for (int i = 0; i < ls.length && i < 12; i++) {
                log("  [qemu] " + ls[i]);
            }
        }
        if (rc == 0) {
            log("✓ 模拟层自检通过");
        } else {
            log("⚠ 模拟层自检失败（exit=" + rc + " = "
                    + (rc > 128 ? "被信号 " + (rc - 128) + " 终止" : "正常退出码") + "），继续初始化");
            log("  （exit=159 通常是 Android seccomp 拦截了某系统调用，详见上方 [qemu] 追踪行）");
        }

        // 解压 DepotDownloader（x64 自包含版）进 rootfs
        File ddZip = new File(binDir, "depotdownloader-x64.zip");
        File ddDir = new File(rootfsDir, "opt/dd");
        deleteRecur(ddDir);
        ddDir.mkdirs();
        unzip(ddZip, ddDir);
        chmodExec(new File(ddDir, "DepotDownloader"));

        // 下载 DST 专用服务器（DepotDownloader 匿名，app 343050 linux x64）
        File dstDir = new File(rootfsDir, "opt/dst");
        deleteRecur(dstDir);
        dstDir.mkdirs();
        List<String> cmd = new ArrayList<String>();
        cmd.add(gbootDir.getAbsolutePath() + "/ld-linux-aarch64.so.1");
        cmd.add("--library-path");
        cmd.add(gbootDir.getAbsolutePath());
        cmd.add(gbootDir.getAbsolutePath() + "/box64");
        cmd.add(ddDir.getAbsolutePath() + "/DepotDownloader");
        cmd.add("-app");
        cmd.add("343050");
        cmd.add("-os");
        cmd.add("linux");
        cmd.add("-osarch");
        cmd.add("64");
        cmd.add("-dir");
        cmd.add(dstDir.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(ddDir);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("HOME", new File(rootfsDir, "root").getAbsolutePath());
        env.put("BOX64_LD_LIBRARY_PATH", rootfsDir.getAbsolutePath()
                + "/usr/lib/x86_64-linux-gnu:" + rootfsDir.getAbsolutePath() + "/lib/x86_64-linux-gnu");
        env.put("GLIBC_TUNABLES", "glibc.pthread.rseq=0");
        Process p = pb.start();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        Pattern pct = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)%");
        String line;
        while ((line = r.readLine()) != null) {
            Matcher m = pct.matcher(line);
            if (m.find()) {
                logThrottle("DST 服务端下载… " + m.group(1) + "%");
            } else if (line.contains("Depot") || line.contains("Total") || line.contains("Failed")) {
                log("  | " + line);
            }
        }
        p.waitFor();
        if (!new File(dstDir, "bin64/dontstarve_dedicated_server_nullrenderer_x64").isFile()) {
            throw new Exception("下载后未找到 64 位服务端主程序");
        }
        log("✓ DST 专用服务器下载解压完成（约 4.6GB）");

        writeClusterConfig();
        log("── 初始化完成！点 ② 启动服务器 ──");
    }

    void copyBinaries() throws Exception {
        File out = new File(binDir, "qemu-x86_64");
        copyAsset("bin/qemu-x86_64", out);
        chmodExec(out);
        File dd = new File(binDir, "depotdownloader-x64.zip");
        copyAsset("bin/depotdownloader-x64.zip", dd);
        File rt = new File(binDir, "runtime-aarch64.tar.gz");
        copyAsset("bin/runtime-aarch64.tarpack", rt);
        FileInputStream rtin = new FileInputStream(rt);
        try {
            Untar.extractTarGz(rtin, gbootDir, null);
        } finally {
            rtin.close();
        }
        File[] kids = gbootDir.listFiles();
        if (kids != null) {
            for (int i = 0; i < kids.length; i++) {
                chmodExec(kids[i]);
            }
        }
    }

    void writeClusterConfig() throws Exception {
        String token = getSharedPreferences("dstcfg", MODE_PRIVATE).getString("token", "");
        String cname = getSharedPreferences("dstcfg", MODE_PRIVATE).getString("cluster", "MyDediServer");
        if (token.length() == 0) {
            return; // 启动时会再引导输入
        }
        String[] roots = {
                new File(rootfsDir, "root/.klei/DoNotStarveTogether").getAbsolutePath(),
                new File(rootfsDir, "root/.klei/.klei/DoNotStarveTogether").getAbsolutePath(),
        };
        for (int i = 0; i < roots.length; i++) {
            File cdir = new File(roots[i] + "/" + cname);
            File mdir = new File(cdir, "Master");
            mdir.mkdirs();
            writeFile(new File(cdir, "cluster_token.txt"), token + "\n");
            writeFile(new File(cdir, "cluster.ini"),
                    "[GAMEPLAY]\ngame_mode = survival\nmax_players = 6\npvp = false\n"
                            + "cluster_intention = cooperative\n\n"
                            + "[NETWORK]\ncluster_description = 由饥荒开服器创建\ncluster_name = "
                            + cname + "\nlan_only_cluster = false\ncluster_password =\n\n"
                            + "[STEAM]\ncluster_port = 10999\n\n"
                            + "[SHARD]\nshard_enabled = true\nbind_ip = 127.0.0.1\nmaster_ip = 127.0.0.1\n");
            writeFile(new File(mdir, "server.ini"),
                    "[NETWORK]\nserver_port = 11000\n\n"
                            + "[SHARD]\nis_master = true\nname = Master\nid = 1\n\n"
                            + "[STEAM]\nmaster_server_port = 27016\nauthentication_port = 8766\n");
            File cave = new File(roots[i] + "/" + cname + "/Caves");
            cave.mkdirs();
            writeFile(new File(cave, "server.ini"),
                    "[NETWORK]\nserver_port = 11001\n\n"
                            + "[SHARD]\nis_master = false\nname = Caves\nid = 2\n\n"
                            + "[STEAM]\nmaster_server_port = 27017\nauthentication_port = 8767\n");
        }
        log("✓ 集群配置已生成（含洞穴配置，如需洞穴再点 ② 前先把 Caves 加入启动）");
    }

    void writeFile(File f, String content) throws Exception {
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(content.getBytes("UTF-8"));
        fos.close();
    }

    /* ---------------- ② 启动（含令牌引导） ---------------- */

    void startServer() {
        if (!isInitialized()) {
            log("✗ 容器未初始化，请先点 ①");
            return;
        }
        if (serverRunning()) {
            log("服务器已在运行中");
            return;
        }
        String token = getSharedPreferences("dstcfg", MODE_PRIVATE).getString("token", "");
        if (token.length() == 0) {
            tokenDialog();
            return;
        }
        doStart();
    }

    void tokenDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("粘贴你的 Klei 集群令牌（正版饥荒联机版 → 游戏内账号页 → 生成服务器令牌）",
                12, 0xFF94A3B8, Typeface.NORMAL));
        box.addView(gap(8));
        final EditText tokenIn = new EditText(this);
        tokenIn.setHint("cluster token");
        tokenIn.setTextSize(13);
        box.addView(tokenIn);
        box.addView(gap(4));
        final EditText nameIn = new EditText(this);
        nameIn.setHint("服务器名（默认 MyDediServer）");
        nameIn.setTextSize(13);
        box.addView(nameIn);

        new AlertDialog.Builder(this)
                .setTitle("集群令牌")
                .setView(box)
                .setPositiveButton("保存并启动", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String tk = tokenIn.getText().toString().trim();
                        if (tk.length() == 0) {
                            log("✗ 令牌不能为空");
                            return;
                        }
                        String nm = nameIn.getText().toString().trim();
                        if (nm.length() == 0) {
                            nm = "MyDediServer";
                        }
                        getSharedPreferences("dstcfg", MODE_PRIVATE).edit()
                                .putString("token", tk).putString("cluster", nm).apply();
                        try {
                            writeClusterConfig();
                        } catch (Exception e) {
                            log("✗ 配置生成失败：" + e);
                        }
                        doStart();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void doStart() {
        Intent i = new Intent(this, DSTService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(i);
        } else {
            startService(i);
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() { refreshStatus(); }
        }, 1500);
    }

    int runBox64Capture(String[] guestCmd, StringBuilder out) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(gbootDir.getAbsolutePath() + "/ld-linux-aarch64.so.1");
        cmd.add("--library-path");
        cmd.add(gbootDir.getAbsolutePath());
        cmd.add(gbootDir.getAbsolutePath() + "/box64");
        for (int i = 0; i < guestCmd.length; i++) {
            cmd.add(guestCmd[i]);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(rootfsDir);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("HOME", new File(rootfsDir, "root").getAbsolutePath());
        env.put("BOX64_LD_LIBRARY_PATH", rootfsDir.getAbsolutePath()
                + "/usr/lib/x86_64-linux-gnu:" + rootfsDir.getAbsolutePath() + "/lib/x86_64-linux-gnu");
        env.put("LD_LIBRARY_PATH", env.get("BOX64_LD_LIBRARY_PATH"));
        // Android 10 seccomp 不放行 rseq，禁用 glibc 的 rseq 注册（否则进程启动即被杀）
        env.put("GLIBC_TUNABLES", "glibc.pthread.rseq=0");
        Process p = pb.start();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        String line;
        while ((line = r.readLine()) != null) {
            if (out != null) {
                out.append(line).append("\n");
            }
        }
        return p.waitFor();
    }

    /* ---------------- 下载（镜像 + 断点续传 + 进度） ---------------- */

    void download(final String tag, final String[] urls, final long size, final File out) throws Exception {
        if (out.isFile() && out.length() == size) {
            log(tag + " 已存在完整下载，跳过");
            return;
        }
        for (int i = 0; i < urls.length; i++) {
            try {
                downloadOne(tag, urls[i], size, out);
                if (out.length() == size) {
                    log("✓ " + tag + " 下载校验通过");
                    return;
                }
                log("✗ " + tag + " 大小不符，换源重试");
                out.delete();
            } catch (Exception e) {
                log("✗ " + tag + " 该源失败[" + e.getClass().getSimpleName() + "]: "
                        + e.getMessage() + "，换源重试");
            }
        }
        throw new Exception(tag + " 所有下载源均失败。网络自检: " + probeNet());
    }

    void downloadOne(String tag, String url, long total, File out) throws Exception {
        long have = out.isFile() ? out.length() : 0;
        if (have > total) {
            out.delete();
            have = 0;
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        if (have > 0) {
            conn.setRequestProperty("Range", "bytes=" + have + "-");
        }
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (!(code == 200 || code == 206)) {
            conn.disconnect();
            throw new Exception("HTTP " + code);
        }
        InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
        FileOutputStream fos = new FileOutputStream(out, have > 0 && code == 206);
        byte[] buf = new byte[65536];
        long got = have;
        long lastLog = 0;
        try {
            int n;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                got += n;
                if (got - lastLog > Math.max(total / 50, 1048576)) {
                    lastLog = got;
                    logThrottle(tag + " " + (got * 100 / total) + "% (" + (got >> 20) + "MB/" + (total >> 20) + "MB)");
                }
            }
        } finally {
            fos.close();
            in.close();
            conn.disconnect();
        }
    }

    String probeNet() {
        StringBuilder sb = new StringBuilder();
        String[][] tests = {
                {"百度", "https://www.baidu.com"},
                {"阿里云", "https://mirrors.aliyun.com"},
                {"GitHub", "https://github.com"},
        };
        for (int i = 0; i < tests.length; i++) {
            sb.append(tests[i][0]).append("=").append(probe(tests[i][1]));
            if (i < tests.length - 1) {
                sb.append(" ");
            }
        }
        sb.append("（若百度也不通=设备网络受限）");
        return sb.toString();
    }

    String probe(final String url) {
        final String[] result = new String[] { null };
        Thread t = new Thread() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(5000);
                    c.setReadTimeout(5000);
                    c.setRequestMethod("HEAD");
                    result[0] = String.valueOf(c.getResponseCode());
                } catch (Throwable tt) {
                    result[0] = tt.getClass().getSimpleName();
                } finally {
                    if (c != null) {
                        c.disconnect();
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
        try {
            t.join(8000);
        } catch (InterruptedException ignore) {
        }
        return result[0] == null ? "超时" : result[0];
    }

    /* ---------------- 工具 ---------------- */

    void unzip(File zip, File destDir) throws Exception {
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip), 65536));
        try {
            byte[] buf = new byte[65536];
            ZipEntry e;
            int count = 0;
            while ((e = zis.getNextEntry()) != null) {
                File out = new File(destDir, e.getName());
                if (!out.getCanonicalPath().startsWith(destDir.getCanonicalPath())) {
                    continue;
                }
                if (e.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File pf = out.getParentFile();
                if (pf != null) {
                    pf.mkdirs();
                }
                FileOutputStream fos = new FileOutputStream(out);
                int n;
                while ((n = zis.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                }
                fos.close();
                count++;
                if (count % 500 == 0) {
                    logThrottle("解压… " + count + " 个文件");
                }
            }
        } finally {
            zis.close();
        }
    }

    void chmodExec(File f) {
        try {
            android.system.Os.chmod(f.getAbsolutePath(), 0755);
        } catch (Throwable ignore) {
        }
    }

    void deleteRecur(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] kids = f.listFiles();
        if (kids != null) {
            for (int i = 0; i < kids.length; i++) {
                deleteRecur(kids[i]);
            }
        }
        f.delete();
    }

    void copyAsset(String assetPath, File out) throws Exception {
        InputStream in = getAssets().open(assetPath);
        FileOutputStream fos = new FileOutputStream(out);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            fos.write(buf, 0, n);
        }
        in.close();
        fos.close();
    }

    /* ---------------- 反馈问题 ---------------- */

    void feedbackDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("描述你遇到的问题，提交后会作为 Issue 发到\nGitHub 仓库 deekoz2/DSTOpener（需浏览器已登录 GitHub）",
                12, 0xFF94A3B8, Typeface.NORMAL));
        box.addView(gap(8));
        final EditText input = new EditText(this);
        input.setHint("例如：初始化卡住 / 服务器启动报错…");
        input.setMinLines(4);
        input.setGravity(Gravity.TOP);
        input.setTextSize(13);
        box.addView(input);
        box.addView(gap(4));
        final CheckBox attach = new CheckBox(this);
        attach.setText("附带环境信息与运行日志");
        attach.setChecked(true);
        attach.setTextSize(13);
        box.addView(attach);

        new AlertDialog.Builder(this)
                .setTitle("反馈问题")
                .setView(box)
                .setPositiveButton("提交到 GitHub", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        submitIssue(input.getText().toString(), attach.isChecked());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void submitIssue(String desc, boolean attach) {
        if (desc == null || desc.trim().length() == 0) {
            log("✗ 请先填写问题描述再提交");
            return;
        }
        String d = desc.trim();
        if (d.length() > 3000) {
            d = d.substring(0, 3000) + "…（已截断）";
        }
        String title = "[APP反馈] " + d.split("\n")[0];
        if (title.length() > 80) {
            title = title.substring(0, 80);
        }
        StringBuilder b = new StringBuilder();
        b.append(d).append("\n\n---\n").append(envInfo());
        if (attach) {
            b.append("\n\n<details><summary>运行日志</summary>\n\n```\n")
             .append(recentLog(40)).append("\n```\n\n</details>");
        }
        String body = b.toString();
        if (body.length() > 6000) {
            body = body.substring(0, 6000);
        }
        String url = ISSUES_URL + "?title=" + Uri.encode(title) + "&body=" + Uri.encode(body);
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            log("→ 已打开浏览器填写 Issue，确认后点「Submit new issue」即提交；");
        } catch (Throwable t) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("issue", "标题: " + title + "\n\n" + body));
                log("✗ 无法打开浏览器，Issue 内容已复制到剪贴板，");
                log("  请手动到 " + ISSUES_URL + " 粘贴提交");
            } catch (Throwable t2) {
                log("✗ 无法打开浏览器且复制失败：" + t.getMessage());
            }
        }
    }

    String versionOf(String pkg) {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    String envInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("- APP: 饥荒开服器 v").append(versionOf(getPackageName()));
        sb.append("\n- Android: ").append(Build.VERSION.RELEASE)
          .append(" (API ").append(Build.VERSION.SDK_INT).append(")");
        sb.append("\n- 设备: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL);
        sb.append("\n- 容器: ").append(isInitialized() ? "已初始化" : "未初始化");
        sb.append("\n- 服务器: ").append(serverRunning() ? "运行中" : "未运行");
        sb.append("\n- rootfs: Ubuntu 22.04.5 base amd64（qemu 内置容器）");
        return sb.toString();
    }

    String recentLog(int n) {
        int from = history.size() > n ? history.size() - n : 0;
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < history.size(); i++) {
            sb.append(history.get(i)).append("\n");
        }
        return sb.toString();
    }

    void showHelp() {
        log("── 使用说明 ──────────────────────────");
        log("1. 需要正版饥荒联机版账号：游戏内账号页生成「服务器令牌」；");
        log("2. 点 ① 初始化：下载 rootfs(30MB) + DST 专用服务器(约 4.6GB)，");
        log("   国内镜像加速 + 断点续传，全部在 APP 私有目录内；");
        log("3. 点 ② 启动：输入集群令牌，qemu 拉起 64 位服务器；");
        log("4. 好友联机：同一 Wi-Fi 填 你的IP:10999，外网需内网穿透；");
        log("5. 性能提示：x86 程序经模拟运行，建议 4 人以内；");
        log("6. 停止：点 ③（强制结束进程）。");
        log("──────────────────────────────────────");
    }

    /* ---------------- 日志 ---------------- */

    void append(final String s) {
        ui.post(new Runnable() {
            @Override public void run() {
                history.add(s);
                if (history.size() > 400) {
                    history.remove(0);
                }
                logView.append(s + "\n");
                logScroll.post(new Runnable() {
                    @Override public void run() {
                        logScroll.fullScroll(View.FOCUS_DOWN);
                    }
                });
            }
        });
    }

    long lastThrottle = 0;

    void logThrottle(final String s) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastThrottle < 700) {
            return;
        }
        lastThrottle = now;
        append(s);
    }

    void log(final String s) {
        append(s);
    }
}
