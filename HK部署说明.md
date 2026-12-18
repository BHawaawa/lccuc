# HK 常驻浏览器与网页声音

浏览器主机：`165.99.43.69`，Ubuntu 24.04。浏览器由 `lccuc` 专用账户运行，API 仅监听 `127.0.0.1:18765`。游戏服务器通过受限账户 `lccuc-tunnel` 的 SSH 密钥连接。项目和发布包不包含 root 密码。

## 游戏服务器连接

本机开发实例 `run/config/lccuc-browser` 已配置 HK 连接。启动新版本模组时会自动建立 SSH 隧道，断线后自动重连。远端 Chromium 独立运行，Minecraft 退出仅关闭隧道。

迁移到正式 Minecraft 服务器时，将私有连接包中的 `config/lccuc-browser` 文件夹放入服务器根目录。三个必需文件为 `config.json`、`hk_ed25519`、`known_hosts`。这些文件包含服务密钥和 SSH 私钥，只能放在游戏服务器上，不要放入客户端整合包、公开下载包或代码仓库。Linux 上将私钥权限设为 `600`，并安装 OpenSSH 客户端。

Windows 推荐在私有连接包解压目录执行 `powershell -ExecutionPolicy Bypass -File .\setup-hk.ps1 -GameDirectory 'D:\MinecraftServer'`。脚本会复制连接文件并收紧文件权限，避免 OpenSSH 拒绝权限过宽的私钥。手工复制后也应运行该脚本处理权限。

配置字段：`endpoint` 为 `http://127.0.0.1:18766`；`autoStart=false`；`audioEnabled=true`；`sshHost=165.99.43.69`；`sshPort=22`；`sshUser=lccuc-tunnel`；`sshRemotePort=18765`。`sshIdentityFile` 和 `sshKnownHostsFile` 默认相对于 `config/lccuc-browser`。实际服务 token 只放在私有配置中。

客户端只安装 0.3.1 模组和 Fabric API，不需要 Node、Chromium、FFmpeg、SSH 或上述连接文件。Minecraft 服务器需要 OpenSSH 客户端，无需本地浏览器运行依赖。

## 声音

HK 使用 PulseAudio 虚拟声卡和 FFmpeg 采集完整浏览器声音，覆盖 HTML 音视频、WebAudio 和跨域框架。不同处理器使用独立声卡，同一处理器的多个屏幕只播放一份声音。一个浏览器中多个标签页同时发声时会混合输出。

声音通过与画面相同的 Minecraft 服务器转发给有观看订阅的玩家。单声道 22050 Hz、16 位 PCM，每 100 毫秒分块，约 44 KB/s/处理器/观看玩家，另加协议开销。使用有界缓冲，拥塞时丢弃过时声音以避免持续累积延迟。

音量跟随 Minecraft 的“主音量”和“唱片机/音符盒”设置；鼠标操作面板的“声音：开/关”仅影响自己。输出使用操作系统默认音频设备，无空间衰减。流是低延迟尽力同步，不提供严格的逐帧音画同步或跨玩家统一时钟；网络抖动时音画可能有偏差。

## 服务维护

```bash
systemctl status lccuc-browser lccuc-pulse
journalctl -u lccuc-browser -n 100 --no-pager
journalctl -u lccuc-pulse -n 100 --no-pager
systemctl restart lccuc-browser
```

两个服务设置为开机启动，进程异常退出自动重启。浏览器源码和依赖在 `/opt/lccuc-browser`，配置在 `/etc/lccuc-browser/config.json`，持久数据在 `/var/lib/lccuc/profiles`，浏览器程序在 `/var/lib/lccuc/browsers`。默认最多 3 个常驻处理器、每个 8 个标签页，以适应该主机现有内存和其他服务。按实际负载调整。

已通过 HK 的 6 项服务测试，涵盖真实视频声音、处理器音频隔离、采集进程异常恢复、Cookie/站点数据与播放状态恢复；Minecraft 服务端 GameTest 已验证模组自动建立 HK 隧道并访问启用音频的服务。双客户端的游戏内音画同步仍需实机验收。

升级时先保存并停止浏览器服务，替换源码和锁文件，执行 `npm ci`，再启动。备份包含配置与 profiles，建议停止服务后进行。不要删除 profiles，否则会丢失登录和页面恢复状态。

本机出现离线时检查 `config/lccuc-browser/tunnel.log` 和 `/lccuc_browser status`。隧道私钥仅授予本浏览器端口转发权限，不能用于 shell 登录。不要将浏览器 HTTP API 直接开放到公网。
