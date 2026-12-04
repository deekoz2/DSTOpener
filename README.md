# DSTOpener · 饥荒开服器

**Don't Starve Together 专用服务器 · Android 一键开服 APP：内置 qemu 容器，完全独立运行，无需 Termux。**

配套说明：本 APP 使用 Klei 官方发布的 Linux 专用服务器（Steam app 343050），通过 qemu-x86_64 在 ARM64 设备上模拟运行。姊妹项目：[StarDewOpener](https://github.com/deekoz2/StarDewOpener)（星露谷物语开服器）。

## ⚠️ 实验性声明

DST 官方只有 x86 架构服务端，本 APP 通过 **qemu 指令模拟**运行，性能损耗显著：

- 建议 4 人以内小服，预期 tick 率低于官方（30）
- 需要约 **6GB 存储空间**（rootfs + 服务端 4.6GB + 缓存）
- 需要 Android 8.0+
- 服务端启动逻辑已在沙箱验证（引擎/资源/Steam API 全部加载），但模拟运行的长时稳定性需真机检验——遇到问题请用 APP 内「反馈问题」

## 使用

1. 从 [Releases](https://github.com/deekoz2/DSTOpener/releases) 下载 `dst-launcher.apk` 安装；
2. 点 **① 初始化**（rootfs 30MB + DST 专用服务器约 4.6GB，国内镜像 + 匿名 Steam 协议 + 断点续传）；
3. 点 **② 启动** → 首次提示输入 **Klei 集群令牌**（正版饥荒联机版 → 游戏内账号页生成）；
4. 服务器启动后：同一 Wi-Fi 的好友在游戏里「浏览游戏 → 直接连接」填 `你的IP:10999`；外网联机需 frp / Tailscale 等内网穿透；
5. 停止：点 **③**。

配置文件（世界参数/端口）位于 APP 私有目录 `rootfs/root/.klei/DoNotStarveTogether/<集群名>/`。

## 自己构建（无需 Android Studio）

```sh
apt install openjdk-17-jdk-headless aapt dalvik-exchange apksigner zip
curl -L -o /tmp/android.jar \
  https://raw.githubusercontent.com/Sable/android-platforms/master/android-30/android.jar
cd app && SDK_JAR=/tmp/android.jar bash build.sh
# 产物: app/build/dst-launcher.apk
```

## 技术实现

- **容器**：qemu-x86_64（静态）+ Ubuntu 22.04 amd64 rootfs + i386/x86_64 兼容库包（curl-gnutls/krb5/openssl 等约 30 个运行库）
- **下载**：DepotDownloader（Steam 协议匿名下载，内置）+ Ubuntu 镜像多源回退 + 字节校验 + 断点续传
- **服务托管**：前台 Service 持有 qemu 进程，stdout/stderr 合流回显到界面
- targetSdk 28（允许私有目录执行文件），minSdk 24

## 许可

- APP：Apache-2.0
- 内置 qemu：GPL-2.0/3.0（[qemu-project/qemu](https://gitlab.com/qemu-project/qemu)）
- 下载器：DepotDownloader（[SteamRE/DepotDownloader](https://github.com/SteamRE/DepotDownloader)，GPL-3.0）
- DST 服务端版权归 Klei Entertainment 所有，本 APP 不分发任何游戏文件（由用户设备按 Steam 协议匿名拉取）
- 如果你喜欢饥荒，请支持正版。
