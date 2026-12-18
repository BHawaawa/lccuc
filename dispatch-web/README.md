# MTR 独立调度网站

调度网站是单独的 Node.js 24 服务，可部署在 Minecraft 主机或另一台主机上。默认使用直接 TCP 映射模式，打开端口即可访问和操作。地图、列车状态和调度操作通过 Minecraft 上的灵创工艺桥接读取或执行。网站适用于 Minecraft 1.20.1 Fabric 和官方 MTR 4.0.5。

## 随 Minecraft 服务端启动

将 `lccuc-0.13.1.jar` 放入远程服务器的 `mods/`，替换旧版后启动服务端。安装 MTR 4.0.5 的专用服务器会自动启动调度网站，默认监听 `127.0.0.1:14100`。Windows x64 与 Linux x64 的 Node 运行时随 JAR 提供。其他平台使用 PATH 上支持 `node:sqlite` 的 Node，也可用 `node` 配置项指定可执行文件路径。日志在 `config/lccuc-dispatch/site.log`。

首次使用时，网站会自动创建 `user` 管理员，默认密码为 `user123456`。登录后请立即修改密码。也可以在 `config/lccuc-dispatch/bootstrap-password.txt` 写入至少 10 个字符的自定义密码，网站会创建管理员并删除一次性密码文件。已有独立网站账号时，先停掉旧网站，然后将它的 `accounts.sqlite` 移至 `config/lccuc-dispatch/data/`，或通过 `dataDir` 指向原来的数据库目录。升级会保留已有数据库。

远程服务端的设置文件为 `config/lccuc-dispatch/site.properties`，改动后重启生效。

### 公网 IP + TCP 端口映射

在面板选择 TCP，将公网 `14188` 转发到服务端 `14100`。默认配置已经监听所有网络接口，不需要设置 `origin`，也不需要登录。

```properties
bind=0.0.0.0
port=14100
# direct=true 为默认值
```

重启 Minecraft 服务端后，在浏览器打开公网 TCP 映射地址，例如 `http://203.0.113.10:14188`。此模式不检查浏览器来源、不要求账号登录，连接到该端口的客户端可以直接执行调度操作。桥接端口 `18766` 无需映射。不要把该端口暴露给不可信用户。

### HTTPS 部署

如果端口映射为公网 `14188` → 内网 `14100`，且面板只做 TCP 转发，可以让网站直接提供 HTTPS。将域名指向映射公网 IP，准备对应域名的 PEM 格式证书链和私钥，放到配置目录中，然后写入以下配置（替换示例域名）。

```properties
bind=0.0.0.0
port=14100
origin=https://dispatch.example.com:14188
tlsCert=fullchain.pem
tlsKey=privkey.pem
```

浏览器打开 `https://dispatch.example.com:14188`。如果面板或反向代理负责 HTTPS，省略 `tlsCert` 和 `tlsKey`，保留与浏览器一致的 `origin`。跟网站同机的代理可访问默认回环监听。跨机器或容器的代理需要 `bind` 指向它可以访问的接口，并限制后端端口的访问范围。Minecraft 桥接端口 `18766` 固定在回环地址。

## 独立部署

需要继续独立运行网站时，在 `site.properties` 设置 `enabled=false`，保留原桥接环境变量 `LCCUC_MTR_BRIDGE_TOKEN`，然后按下述方式启动独立网站。两种部署方式都使用同一格式的账号数据库。

## 在同一台 Windows 主机启动

1. 更新 Minecraft 服务端的灵创工艺 JAR。在 PowerShell 中生成桥接密钥，并从同一终端启动 Minecraft 服务端脚本，让服务端继承环境变量。持久部署时可在两个服务各自的环境配置中保存同一密钥。

   ```powershell
   $env:LCCUC_MTR_BRIDGE_TOKEN = node -p "require('node:crypto').randomBytes(32).toString('base64url')"
   ```

2. 在网站目录中创建第一个管理员。在同一 PowerShell 中继续，或为网站进程配置上一步的同一密钥。PowerShell 7 的 `-MaskInput` 会遮住密码输入。设定至少 10 个字符的密码。

   ```powershell
   $env:DISPATCH_BOOTSTRAP_PASSWORD = Read-Host '首个管理员密码' -MaskInput
   node server.mjs bootstrap user
   Remove-Item Env:DISPATCH_BOOTSTRAP_PASSWORD
   node server.mjs
   ```

3. 打开 `http://127.0.0.1:14100` 并用 `user` 登录。从地图或列车列表选中列车，选目标站台，点击「下发调度」。游戏内 OP 命令 `/lccuc_mtr console` 可查看桥接是否启动。

网站默认监听 `127.0.0.1:14100`，Minecraft 桥接固定监听游戏主机的 `127.0.0.1:18766`。桥接密钥只配置在两个服务端。轮换密钥时同步更新两端并重启。

## 给其他玩家访问

在 HTTPS 反向代理中将调度专用域名的站点根路径转发到网站进程。启动网站前把 `DISPATCH_ORIGIN` 设为用户浏览器中的精确源地址，例如 `https://dispatch.example.com`。代理与网站同机时保留回环监听。

网站与 Minecraft 分开部署时，可从网站主机经 SSH 转发游戏桥接端口。用部署账号替换命令中的 `operator@minecraft-host`，并保持转发运行。

```sh
ssh -NT -o ExitOnForwardFailure=yes -L 127.0.0.1:28766:127.0.0.1:18766 operator@minecraft-host
```

为网站进程设置 `DISPATCH_BRIDGE_URL=http://127.0.0.1:28766/lccuc-mtr/`。公开的反向代理入口只需指向网站。

| 环境变量 | 默认值及用途 |
| --- | --- |
| `LCCUC_MTR_BRIDGE_TOKEN` | 网站和 Minecraft 共用的桥接密钥。 |
| `DISPATCH_DIRECT` | `true`，直接 TCP 模式。设置为 `false` 才恢复账号和来源校验。 |
| `DISPATCH_BIND` | `0.0.0.0`。网站监听地址。 |
| `DISPATCH_PORT` | `14100`。网站监听端口。 |
| `DISPATCH_BRIDGE_URL` | `http://127.0.0.1:18766/lccuc-mtr/`。网站后端连接游戏桥接的地址。 |
| `DISPATCH_DATA_DIR` | `server.mjs` 旁的 `data` 目录，保存 `accounts.sqlite`。建议纳入备份。 |
| `DISPATCH_BOOTSTRAP_PASSWORD` | 仅创建首个管理员时使用。 |

## 管理账号

- **只读账号**可查看轨道、站台和实时列车，能修改自己的密码。
- **管理员**可在线下发调度、调整站序和电梯设置。在「账号管理」中可新增、停用、删除账号、分配角色和重置密码。账号管理时至少保留一个启用的管理员。
- 网站账号独立于 Minecraft 玩家名和 OP 权限。会话最长 8 小时，网站重启后需重新登录。密码、权限或启用状态变更后，该账号的旧会话会失效。

运行后端回归测试可在源码目录执行 `node --test server.test.mjs`。

## 调度与编辑

- 选择列车后，可选择站台，也可点击「地图派车」，靠近轨道自动吸附，预览车长覆盖的区间后点击确认。扣车与紧急停车分别用于保持停车和快速制动，恢复或解除扣车后继续当前计划。轨道必须从列车当前行进方向可达。
- 线路选择器中的「新建线路」用于新建，也可以选择现有线路并编辑名称、增删和调整停站。保存后重新生成相关车厂路径。停站规则使用已保存线路与站台，可恢复继承值。
- 电梯设置可作用于全服默认值或指定轿厢。选择单台电梯后可调整其尺寸、偏移、旋转和开门面。
- 列车推送使用 `/api/trains/stream`。如代理开启响应缓冲，将此路径加入代理的缓冲例外。
- 网页顶部的「运行图」可按线路选择起点站和终点站，查看区间列车运行图。横轴为时间，纵轴为站序，支持调整时间范围并拖动横向查看。运行线依据当前线路站序和默认行车间隔绘制，在途列车以黄色圆点标记。


