# sing-box for Android（个人 fork 构建）

基于官方 [SagerNet/sing-box-for-android](https://github.com/SagerNet/sing-box-for-android) 的个人构建，额外加了：

- **在最近任务中隐藏**：设置 → 应用 → 开关。开启后 App 不出现在多任务界面。
- **应用内更新指向本仓库**：设置 → 应用 → 检查更新，下载并安装本仓库 Releases 里的 APK。

## 自动更新怎么运作

```
官方发布新版 sing-box（含 alpha/beta）
  → 本仓库 Actions 每 3 小时检查一次
  → 把 fork 补丁重新叠到官方该版本的提交上（fork 分支）
  → 编译内核 libbox + APK，用本仓库的签名密钥签名
  → 发布到 Releases（tag = v<官方版本号>）
  → 手机上的 App「检查更新」发现新版 → 应用内下载安装
```

## 分支

| 分支 | 内容 |
| --- | --- |
| `ci`（默认分支） | 只有这份 README 和 `.github/`（工作流 + 脚本） |
| `fork` | 官方发版提交 + fork 补丁，APK 从这里编译。CI 会 rebase 并强推它 |
| `dev` | 创建 fork 时官方 `dev` 的原样副本，没用到，可删 |

不要点 GitHub 页面上的 **Sync fork**：官方 `dev` 分支常有未发布的提交，而且会被官方强推。

## 想再加功能

1. 在 `fork` 分支上加提交（不要改 `version.properties`，CI 靠它找官方基线）
2. 推送到 `fork`
3. Actions → Release → Run workflow（或等最多 3 小时）

同一个官方版本的重新构建会发成 `v1.15.0-alpha.16-r1`、`-r2`……，versionCode = 官方 versionCode × 100 + 修订号，所以 App 能识别为新版。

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

Variables（可选）：`SFA_CHANNEL` = `beta`（默认，跟随包括 alpha/beta 在内的最新版）或 `stable`（只跟正式版）。

GitHub 会在仓库 60 天没有活动后停用定时任务，届时在 Actions 页面重新启用即可。

## 许可

GPL-3.0，同上游。仅供个人使用；按上游要求，不得以原名上架任何应用商店。
