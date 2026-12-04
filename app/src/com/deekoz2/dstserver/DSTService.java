package com.deekoz2.dstserver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 饥荒（DST）服务器进程托管服务：
 * box64 动态翻译拉起 amd64 rootfs 内的 64 位专用服务器（bin64），
 * 前台通知保持存活，控制台输出回传界面（缓存最近 400 行）。
 */
public class DSTService extends Service {

    public interface Listener {
        void onServerLog(String line);
        void onServerExit(int code);
    }

    static final String CHANNEL = "dst_server";
    static Process proc;
    static volatile Listener ui;
    static final List<String> logHistory = new ArrayList<String>();
    static Handler h;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        h = new Handler(Looper.getMainLooper());
        startFg();
        if (proc == null) {
            startProc();
        } else {
            append("服务器已在运行中");
        }
        return START_NOT_STICKY;
    }

    void startFg() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "饥荒服务器",
                    NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("饥荒服务器运行中")
                .setContentText("UDP 10999 · 停止请回 APP 点「停止服务器」")
                .setOngoing(true);
        startForeground(3001, b.build());
    }

    void startProc() {
        try {
            File base = getDir("dst", MODE_PRIVATE);
            File bin = new File(base, "bin");
            File rootfs = new File(base, "rootfs");
            File tmp = new File(base, "tmp");
            tmp.mkdirs();
            String token = getSharedPreferences("dstcfg", MODE_PRIVATE)
                    .getString("token", "");
            String cname = getSharedPreferences("dstcfg", MODE_PRIVATE)
                    .getString("cluster", "MyDediServer");

            List<String> cmd = new ArrayList<String>();
            File gboot = new File(base, "gboot");
            cmd.add(new File(gboot, "ld-linux-aarch64.so.1").getAbsolutePath());
            cmd.add("--library-path");
            cmd.add(gboot.getAbsolutePath());
            cmd.add(new File(gboot, "box64").getAbsolutePath());
            cmd.add("./dontstarve_dedicated_server_nullrenderer_x64");
            cmd.add("-conf_dir");
            cmd.add(".klei/DoNotStarveTogether");
            cmd.add("-cluster");
            cmd.add(cname);
            cmd.add("-shard");
            cmd.add("Master");

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(new File(rootfs, "opt/dst/bin64"));
            pb.redirectErrorStream(true);
            Map<String, String> env = pb.environment();
            env.put("HOME", "/root");
            env.put("TMPDIR", "/tmp");
            env.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
            env.put("BOX64_LD_LIBRARY_PATH", "/opt/dst/bin64/lib64:/usr/lib/x86_64-linux-gnu");
            env.put("GLIBC_TUNABLES", "glibc.pthread.rseq=0");
            env.put("LD_LIBRARY_PATH", rootfs.getAbsolutePath() + "/opt/dst/bin64/lib64:"
                    + rootfs.getAbsolutePath() + "/usr/lib/x86_64-linux-gnu");
            env.put("DOTNET_SYSTEM_GLOBALIZATION_INVARIANT", "1");

            proc = pb.start();
            append("✓ 服务器进程已启动（UDP 10999，控制台输出见下）");

            final BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
            new Thread() {
                @Override
                public void run() {
                    try {
                        String line;
                        while ((line = r.readLine()) != null) {
                            append(line);
                        }
                    } catch (Exception ignore) {
                    }
                    int code = -999;
                    try {
                        code = proc.waitFor();
                    } catch (Exception ignore) {
                    }
                    final int c = code;
                    proc = null;
                    stopForeground(true);
                    stopSelf();
                    if (ui != null && h != null) {
                        h.post(new Runnable() {
                            @Override
                            public void run() {
                                if (ui != null) {
                                    ui.onServerExit(c);
                                }
                            }
                        });
                    }
                }
            }.start();
        } catch (Throwable t) {
            append("✗ 启动失败：" + t);
            proc = null;
            stopForeground(true);
            stopSelf();
        }
    }

    static void append(String line) {
        synchronized (logHistory) {
            logHistory.add(line);
            if (logHistory.size() > 400) {
                logHistory.remove(0);
            }
        }
        final String s = line;
        if (ui != null && h != null) {
            h.post(new Runnable() {
                @Override
                public void run() {
                    if (ui != null) {
                        ui.onServerLog(s);
                    }
                }
            });
        }
    }

    /** 停止服务器：SIGTERM → 按名 SIGKILL（同 uid 合法）→ destroyForcibly */
    public static void stopServer() {
        if (proc == null) {
            append("没有在运行的服务器");
            return;
        }
        append("正在停止服务器…");
        try {
            proc.destroy();
        } catch (Throwable ignore) {
        }
        new Thread() {
            @Override
            public void run() {
                try {
                    Thread.sleep(2500);
                } catch (InterruptedException ignore) {
                }
                if (proc != null) {
                    append("进程未响应，强制结束…");
                }
                killByName("dontstarve_dedicated");
                killByName("box64");
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ignore) {
                }
                Process q = proc;
                if (q != null) {
                    try {
                        if (Build.VERSION.SDK_INT >= 26) {
                            q.destroyForcibly();
                        } else {
                            q.destroy();
                        }
                    } catch (Throwable ignore) {
                    }
                }
            }
        }.start();
    }

    static void killByName(String needle) {
        File[] dirs = new File("/proc").listFiles();
        if (dirs == null) {
            return;
        }
        int self = android.os.Process.myPid();
        for (int i = 0; i < dirs.length; i++) {
            String n = dirs[i].getName();
            boolean digits = n.length() > 0;
            for (int j = 0; j < n.length(); j++) {
                if (n.charAt(j) < '0' || n.charAt(j) > '9') {
                    digits = false;
                    break;
                }
            }
            if (!digits) {
                continue;
            }
            int pid = Integer.parseInt(n);
            if (pid == self) {
                continue;
            }
            try {
                FileInputStream fis = new FileInputStream(new File(dirs[i], "cmdline"));
                byte[] buf = new byte[4096];
                int k = fis.read(buf);
                fis.close();
                String cmd = k > 0 ? new String(buf, 0, k).replace('\0', ' ').trim() : "";
                if (cmd.contains(needle)) {
                    android.system.Os.kill(pid, android.system.OsConstants.SIGKILL);
                    append("已 SIGKILL " + pid + " (" + needle + ")");
                }
            } catch (Throwable ignore) {
            }
        }
    }
}
