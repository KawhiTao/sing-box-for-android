# sing-box for Android（个人 fork 构建）

基于官方 [SagerNet/sing-box-for-android](https://github.com/SagerNet/sing-box-for-android) 的个人构建，额外加了：

- **在最近任务中隐藏**：设置 → 应用 → 开关。开启后 App 不出现在多任务界面。
- **应用内更新指向本仓库**：设置 → 应用 → 检查更新，下载并安装本仓库 Releases 里的 APK。
- **自动更新默认开启**：后台每天检查一次，有新版就先下载好，再发通知「更新已下载 · 点按以安装」。点通知进入 设置 → 应用，点「更新」安装。不在后台自动安装：每个新版本都会弹出 Play Protect 的扫描提示，没人点就会一直卡着、VPN 也一直关着。
- **更新后 VPN 自动恢复**：更新前在运行，更新完（或取消、失败）会自己重新连上。
- **通知栏显示当前节点**：如 `PROXY: AUTO-BEST → luck-reality`，并带「切换节点」按钮，不用打开 App。
- **私人 DNS 严格模式提醒**：系统私人 DNS 为严格模式时，首页顶部显示警告卡片。
- **统一延迟（同 Clash 的 unified-delay）**：测速只算一次往返，不含握手，数值和 FlClash 一致。

## 自动更新怎么运作

```
官方发布新版 sing-box（正式版和 alpha/beta 通常同时发）
  → 本仓库 Actions 每 3 小时检查一次
  → fork 补丁分别叠到两个官方版本上：
       稳定版：最新正式版（fork 分支）
       Beta 版：最新预发布版，比正式版新时才出（有 fork-next 分支时用它，否则生成 fork-beta 分支）
  → 编译内核 libbox + APK，用本仓库的签名密钥签名
  → 发布到 Releases（tag = v<官方版本号>，Beta 版标为 Pre-release）
  → 手机上的 App「检查更新」按「更新通道」找新版 → 应用内下载安装
```

App 里 设置 → 应用 →「更新通道」：
- **稳定版**：只装正式版（Releases 里的 Latest）。
- **Beta 版**：正式版和 Beta 版里取版本号最高的那个。
- 从 Beta 切回稳定版不会降级：要等正式版的 versionCode 超过手上的 Beta 才会提示更新（安卓不允许覆盖安装旧版本）。

## 分支

| 分支 | 内容 |
| --- | --- |
| `ci`（默认分支） | 只有这份 README 和 `.github/`（工作流、脚本、内核补丁） |
| `fork` | 官方正式版提交 + fork 补丁，稳定版从这里编译。CI 会 rebase 并强推它 |
| `fork-next` | 官方下一个版本（目前 1.15）的预发布版提交 + 手工移植过去的 fork 补丁，Beta 版从这里编译。官方改动太大、`fork` 的补丁叠不上去时才需要它。CI 会 rebase 并强推它 |
| `fork-beta` | 没有 `fork-next` 时，CI 每次运行把 `fork` 的补丁叠到官方最新预发布版上生成的。**不要手动改**，下次运行会被覆盖 |
| `dev` | 创建 fork 时官方 `dev` 的原样副本，没用到，可删 |

不要点 GitHub 页面上的 **Sync fork**：官方 `dev` 分支常有未发布的提交，而且会被官方强推。

## 想再加功能

1. 在 `fork` 分支上加提交（不要改 `version.properties`，CI 靠它找官方基线）。有 `fork-next` 分支时，同样的提交也 cherry-pick 到它上面
2. 推送到 `fork`（和 `fork-next`）
3. Actions → Release → Run workflow（或等最多 3 小时）。稳定版和 Beta 版会各出一个新包

同一个官方版本的重新构建会发成 `v1.14.8-r1`、`-r2`……，versionCode = 官方 versionCode × 100 + 修订号，所以 App 能识别为新版。

补丁叠到预发布版上有冲突时，只有 Beta 版不出包，稳定版照常发布，这次运行会标红并列出冲突文件。

下一个版本（比如 1.15.0）出正式版时，`fork` 的 rebase 会冲突、稳定版不出包。这时把 `fork-next` rebase 到那个正式版的提交上，推送成 `fork`，再删掉 `fork-next`。

只改了 `ci` 分支（比如内核补丁）而 `fork` 没变时，Run workflow 要勾选 **force**，否则会判定为已发布、不构建。

## 内核补丁

`.github/core-patches/*.patch` 在编译 libbox 前按文件名顺序打到官方 sing-box 源码上（`git apply`）。某个补丁对新版打不上时只跳过它并在 Actions 里给出警告，不阻塞发版。

| 补丁 | 作用 |
| --- | --- |
| `0001-urltest-unified-delay.patch` | URL 测试在同一连接上再请求一次，只计第二次的耗时 |

## 补丁和官方冲突时

工作流会失败并报出冲突文件（GitHub 会发邮件）。手动处理：

```bash
git fetch upstream
git checkout fork
git rebase --onto <官方新版的 Bump version 提交> <当前官方基线提交> fork
# 解决冲突后
git push --force-with-lease origin fork
```

然后重新运行工作流。当前官方基线 = `git log -1 --format=%H fork -- version.properties`。

## 需要的仓库设置

Secrets（Settings → Secrets and variables → Actions）：

| 名称 | 内容 |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | 签名密钥库文件的 base64 |
| `SIGNING_KEYSTORE_PASSWORD` | 密钥库密码 |
| `SIGNING_KEY_ALIAS` | 密钥别名 |
| `SIGNING_KEY_PASSWORD` | 密钥密码 |

**密钥库丢了就无法覆盖更新**，只能卸载重装。务必在别处备份。

Variables（可选）：`SFA_CHANNEL` = `both`（默认，稳定版和 Beta 版都出）或 `stable`（只出稳定版）。手动运行时可以选只检查其中一个通道。

GitHub 会在仓库 60 天没有活动后停用定时任务，届时在 Actions 页面重新启用即可。

## 许可

GPL-3.0，同上游。仅供个人使用；按上游要求，不得以原名上架任何应用商店。
