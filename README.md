# KKMCL - Minecraft 启动器

[![Java](https://img.shields.io/badge/Java-21+-blue)](https://adoptium.net/)

一个纯净、轻量、跨平台的 Minecraft 自定义启动器。

- ✅ 支持 Minecraft 正式版 / 快照版 / 旧版本
- ✅ 支持 Fabric / Quilt / Forge / NeoForge 模组加载器
- ✅ 自动安装与修复（客户端 jar、依赖库、全量资源、加载器）
- ✅ 版本管理：按版本管理模组 / 资源包 / 光影 / 存档，支持版本重命名、删除与校验修复
- ✅ 离线登录 / 微软正版登录（OAuth 2.0 设备码流程）
- ✅ 整合包（`.mrpack`）一键安装
- ✅ Modrinth 模组搜索与下载
- ✅ 缺少 Java 时自动下载 Eclipse Temurin JRE（8 / 17 / 21 / 25）
- ✅ 游戏异常退出后自动分析崩溃报告
- ✅ 存档 zip 备份、模组 / 资源包 / 光影启停与删除
- ✅ 下载页版本搜索 / 只看已安装 / 刷新列表，启动页快捷键与日志智能滚动
- ✅ Minecraft.net 最新快照文章杂志页，支持后台机翻与本地缓存

---

## 下载与使用

前往 [Releases](https://github.com/LYCreeper2013/Kernel-Key-Minecraft-Launcher-Version) 下载对应系统的启动器包。

| 系统 | 格式              |
|----|-----------------|
| Windows | `.jar` 或 `.zip` |
| macOS | `.jar`          |
| Linux | `.jar`       |

> 如使用源码运行，请确保已安装 Java 21+。

### 基本使用

1. 打开「下载」页，在版本列表里点击要安装的 Minecraft 版本（列表里带 `✓` 的是已安装版本）。
2. 在弹出的安装对话框里选择加载器（原版 / Fabric / Quilt / Forge / NeoForge）后点「开始安装」；
   已存在的版本会提示改为「校验并修复」。
3. 回到「启动」页选择已安装的版本，设置 Java 与内存后点「启动游戏」。
   Java 默认是「自动选择（推荐）」：启动器会按版本要求挑选最合适的运行时；
   本机没有合适 Java 时，点「下载 Java…」即可自动安装（也可以直接启动，缺失时会弹窗询问）。

> 启动流程参考 HMCL：使用系统本地编码传递游戏日志、按版本判断快速联机参数、
> 自动添加 `-Dminecraft.client.jar`、Log4j/JNDI 与 FML 兼容开关、G1 回收器调优，
> 并兼容 26.x 新的原生库子目录布局。
>
> 游戏异常退出后，启动器会读取本次启动产生的 `crash-reports/crash-*.txt`
> 或 `hs_err_pid*.log`，弹窗显示崩溃原因与日志摘要。

「启动」页右上角还可以打开 **版本管理** 与 **设置**
（游戏目录、下载源、并发数、游戏窗口尺寸、高级启动参数）。

### 版本管理

点「启动」页的 **版本管理** 打开新界面，左侧选择版本，右侧管理该版本：

- **模组**：列出 `mods` 目录，搜索、启用 / 禁用（`.disabled` 后缀）与删除。
- **资源包**：列出 `resourcepacks` 目录，支持 zip 文件和资源包文件夹。
- **光影**：列出 `shaderpacks` 目录，支持 zip 文件和光影包文件夹。
- **存档**：列出 `saves` 里的世界，可备份为 zip（存到 `backups`）或删除。

列表样式与下载页一致：每项显示图标、名称、简介，右侧是启用状态与体积。
图标取自包内 `icon.png` / `pack.png` / `logoFile`，存档取世界目录里的
`icon.png`；名称与简介从模组元数据（`fabric.mod.json`、`mods.toml`、
`pack.mcmeta`）与存档 `level.dat` 读取，并按名称在麦块开放 API 里
补上中文译名与中文简介（滚动到哪翻译到哪，结果有本地缓存）。
- **版本名称**：输入新名称并点「重命名」，会同步重命名版本目录、JSON 与 jar，
  并更新 JSON 里的 `id` / `jar` 字段；有版本继承它时会拒绝改名。
- 另保留 **校验并修复**、**打开版本目录** 与 **删除** 操作。

分类目录跟随游戏的读取位置：开启版本隔离时是 `versions/<版本名>/` 下的
`mods` / `resourcepacks` / `shaderpacks` / `saves`，否则是游戏根目录。

「启动」页快捷键：`F5` 刷新版本列表、`Ctrl+Enter` 启动游戏、`Ctrl+,` 打开设置。
日志向上翻阅时不会被新日志强行拽回底部。

「下载」页的 Minecraft 版本列表上方支持按版本号搜索、勾选「只看已安装」，
以及强制刷新远程版本清单。

配置文件、账号数据与默认游戏目录存放在系统应用数据目录：

- Windows: `%APPDATA%\KKMCL`
- macOS: `~/Library/Application Support/KKMCL`
- Linux: `$XDG_DATA_HOME/KKMCL`（或 `~/.local/share/KKMCL`）

自动下载的 Java 运行时会放在上述目录的 `java/` 子目录中，不会修改系统环境变量。

---

## 从源码构建

```bash
mvn package
```

构建产物：

- `target/KKMCL.jar` —— 可执行胖 JAR，入口类 `cn.lycreeper.Launcher`
- `target/KKMCL.exe` —— Windows 启动器（由 launch4j 生成）

> 没有安装 Maven 时也可以直接编译（依赖都在 `libs/`）：
>
> ```bash
> javac -encoding UTF-8 -cp "libs/*" -d target/classes "@target/sources.txt"
> ```
>
> 其中 `target/sources.txt` 是 `src/main/java` 下所有 `.java` 文件的路径清单。
>
> `libs/` 里除 Gson 与 MP3 解码库外，还包含 TwelveMonkeys 的
> `imageio-webp`（及其 `imageio-core`、`common-*` 依赖），用于解码
> Modrinth / 麦块返回的 WebP 图标；用 Maven 构建时由 `pom.xml` 自动拉取。

---

## 项目结构

```
src/main/java/cn/lycreeper/
├── Launcher.java            # 程序入口
├── core/                    # 配置、路径、异步工具、任务监视器
├── net/                     # HTTP（镜像 / 重试 / sha1 校验）
├── version/                 # 版本清单、解析、安装、加载器安装（Fabric/Quilt/Forge/NeoForge）
├── launch/                  # 游戏启动（参数拼装、进程管理、崩溃报告）
├── util/                    # 账号、Java 探测/下载、整合包、Modrinth 服务
│   └── translation/         # 杂志机翻：提供方、缓存、术语归一化与批处理
└── ui/                      # Swing 界面（面板 + 对话框）
```

---

## 许可证

[LICENSE.md](LICENSE.md)
