# 第三方说明

建筑工坊使用 Three.js 0.170.0（含 OrbitControls）与 Lucide 0.468.0，随包保留 `lccuc-studio/three.LICENSE`、`lccuc-studio/lucide.LICENSE`。OrbitControls 改为本地相对导入。

本项目根据 MCEF 的离屏浏览器渲染思路实现服务器共享网页。没有复制、修改或打包 MCEF、WebDisplays 或 java-cef 源码，也没有将 MCEF 声称为本项目原创。

- 参考页面：https://www.mcmod.cn/class/8644.html
- MCEF：https://github.com/CinemaMod/mcef
- 本项目使用 Playwright 驱动独立的 Chromium 进程，Playwright 使用 Apache-2.0 许可证：https://github.com/microsoft/playwright/blob/main/LICENSE
- Chromium 的许可证及第三方声明随安装的浏览器分发：https://www.chromium.org/chromium-projects/
- Fabric API、Fabric Loader、Fabric Loom 和 Minecraft/Yarn 依赖继续使用各自的许可证与使用条款。本项目构建产物不分发 Minecraft 游戏文件。

0.6.0 离线包重新分发官方 Node.js 22 Windows x64、Playwright 1.57.0 与对应 Chromium 1200、FFmpeg 1011、winldd 1007 组件。Node 在开发准备阶段从官方目录获取并校验 SHA-256。Node LICENSE、Playwright/LICENSE/NOTICE 和各浏览器组件附带的许可证/第三方声明一并保留在内置 windows-x64.zip 中，启动后位于 runtime/offline-<校验标识> 目录。安装不联网。

0.6.0 的音频扩展由本项目编写，使用 Chromium 的 tabCapture、Web Audio / AudioWorklet API；不再分发或运行 WASAPI 原生辅助程序，也不依赖 .NET Framework、Windows Audio 服务、PulseAudio 或外部 FFmpeg 采集进程。Chromium 自带的媒体解码组件继续保留其许可证。

0.6.0 的空间混音由本项目实现，未包含 Dolby Atmos 解码器、Dolby 授权或相关品牌认证。
