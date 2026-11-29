# Android 在线更新

APK 不通过应用商店分发，GitHub Release（或自建静态地址）就是更新渠道。客户端只读取一份静态清单，**不调用任何版本查询 API**（例如 `api.github.com`），也就没有匿名配额、限流和 token 的问题。

## 1. 更新地址

清单地址在构建期写死为 `UPDATE_FEED_URL`：

```properties
# 默认值（app/build.gradle.kts）
https://github.com/hmilyld/zerochat/releases/latest/download/update.json
```

自建分发时覆盖：

```bash
./gradlew :app:assembleRelease \
  -PzchatRelayBaseUrl=https://relay.zchat.cc \
  -PzchatUpdateFeedUrl=https://download.example.com/zerochat/update.json
```

显式传空（`-PzchatUpdateFeedUrl=`）表示关闭在线更新：关于页入口仍显示，点击只解释未配置，不发起请求。

地址必须是 `https://`；release 构建会直接拒绝明文地址。清单里的 `apkUrl` 也必须是 `https://`，否则该版本被视为没有安装包。

`releases/latest/download/update.json` 是 GitHub CDN 上的静态文件，不是 API 请求。它依赖一条硬约束：**只有 Android 发布创建 GitHub Release**。Web/relay 的发布只打 tag 和推镜像；如果它们也创建 Release，GitHub 的全局 `latest` 会被顶到没有 `update.json` 的 Release，客户端的更新检查就会 404。

自动检查会向清单地址发起一个匿名 GET（`User-Agent` 只带应用版本），不发送房间码、消息或任何账号信息。不想让应用联网，可以用 `-PzchatUpdateFeedUrl=` 关闭整个在线更新（关于页的入口仍然显示，但只会提示未配置）。

## 2. 清单格式

清单由发布工作流生成（`packages/android/tools/write-update-manifest.mjs`）：

```json
{
  "versionName": "0.5.6",
  "versionCode": 26,
  "tag": "android-v0.5.6",
  "title": "ZeroChat 0.5.6",
  "notes": "### Added\n- Android 在线更新：关于页手动检查 + 启动静默检查。\n\n### Fixed\n- 非法更新地址不再导致启动崩溃。",
  "pageUrl": "https://github.com/hmilyld/zerochat/releases/tag/android-v0.5.6",
  "apkUrl": "https://github.com/hmilyld/zerochat/releases/download/android-v0.5.6/zchat-0.5.6.apk",
  "apkSize": 17693214,
  "apkSha256": "3f8a…"
}
```

| 字段 | 必需 | 说明 |
|---|---|---|
| `versionName` | 是 | 必须能解析为 `主.次.补丁`；解析失败时整份清单作废 |
| `versionCode` | 否 | 识别只涨构建号的热修；缺省为 0 |
| `tag` | 否 | Android 发布 tag，形如 `android-v<version>` |
| `title` | 否 | 缺省为 `tag` |
| `notes` | 否 | 由发布工作流从 `CHANGELOG.md` 提取：优先 `## [android-v<version>]`，兼容旧的 `## [<version>]`；两者都没有或为空则发布失败 |
| `pageUrl` | 否 | 没有 APK 时给用户打开 Release 页面的入口 |
| `apkUrl` | 否 | 必须钉到当前 tag，且必须是 https |
| `apkSize` | 否 | 用于展示大小；服务端 Content-Length 优先 |
| `apkSha256` | 否 | 声明了就必须是 64 位十六进制；提供时强制执行校验 |

**`apkUrl` 不能写成 `releases/latest/download/…`**：否则用户点「下载 0.5.6」时可能拿到 0.5.7 的安装包，清单里的哈希也会对不上。

更新说明直接取自仓库的 `CHANGELOG.md`，客户端弹窗会把 `###` 标题和 `-` 列表渲染成可读的段落，保证「更新里说改了什么」和 CHANGELOG 一致。

## 3. 检查时机

| 场景 | 行为 |
|---|---|
| 启动时 | 静默检查，24 小时内最多一次；只有发现新版本才弹窗 |
| 关于页「检查更新」 | 忽略 24 小时间隔和「稍后」记录 |
| 网络不可达 | 不记录检查时间，下次启动可重试 |
| 服务端返回错误 / 清单损坏 | 记录检查时间，避免反复请求 |
| 用户点「稍后」 | 记住该版本，之后不再自动提示；手动检查仍然可见 |

「更新」以语义化版本为准，`versionCode` 只作决胜：只涨构建号的热修也算更新，但构建号不能把更低的版本名判成更新。

## 4. 下载与校验

1. **SHA-256**：清单公布哈希时逐字节比对，截断或串包立即删除 `.part` 并失败；
2. **包名一致性**：`getPackageArchiveInfo` 读出的包名必须与当前应用一致；
3. **签名一致性**：比较签名证书的 SHA-256（API 26–27 用 `signatures`，28+ 用 `signingInfo`）。

系统安装器本身也会拒绝异签名包，但那时只有系统级报错；客户端先查才能给出「这个包不是官方发布的」这种可解释的提示。

安装包下载到 `cacheDir/updates/`，通过现有的 `FileProvider`（authority `${applicationId}.fileprovider`）交给系统安装器。文件在用户确认安装前必须保留；旧包在下次下载前清理。

## 5. 安装前置条件

- 清单声明 `REQUEST_INSTALL_PACKAGES`；
- 用户需在系统设置中允许本应用安装应用。客户端通过 `canRequestPackageInstalls()` 检测，未授权时跳 `ACTION_MANAGE_UNKNOWN_APP_SOURCES`，并保留已下载的安装包，授权回来可直接再点安装。

## 6. 发布

`release-apk.yml` 在推送 `android-v<version>` tag 时：

1. 构建签名 APK，命名为 `zchat-<versionName>.apk`；
2. 运行 `tools/write-update-manifest.mjs` 生成 `update.json`，`apkUrl` 钉到当前 `android-v*` tag，写入大小与 SHA-256；
3. 从 `CHANGELOG.md` 的 `## [android-v<version>]` 段落提取更新说明（兼容旧的 `## [<version>]`；两处都没有则工作流失败），写入 `notes`，同时作为 GitHub Release 正文；
4. 把 APK、`.sha256` 和 `update.json` 一起上传到该 Release。

客户端读取 `releases/latest/download/update.json`，拿到清单后再从 `apkUrl` 下载。GitHub Release 页面和更新弹窗展示的是同一段 CHANGELOG 内容。Web/relay 的发布不会创建 GitHub Release，因此不会影响这个 `latest`。

## 7. 边界场景

| 场景 | 行为 |
|---|---|
| 构建时把更新地址留空 | 关于页入口仍显示；点击提示未配置，不发起请求 |
| Release 未附带 `update.json` | 检查失败（不再回退 API） |
| `CHANGELOG.md` 没有 `## [android-v<version>]` / `## [<version>]` 段落或段落为空 | 发布工作流失败，避免发出空的更新说明 |
| Web/relay 误建了 GitHub Release | 会把全局 `latest` 顶到没有 `update.json` 的 Release；不要这样做 |
| Release 未附带 APK | 弹窗提供「打开 Release 页面」 |
| 下载中断 | 删除 `.part`，下次重新下载；不实现断点续传 |
| 存储空间不足 | 捕获写失败，提示检查空间 |
| 签名或包名不符 | 删除安装包并拒绝安装 |

## 8. 发布前手动验证

自动化单测覆盖清单解析、版本比较、清单 URL 与校验判定；下面这些依赖 Android 系统的路径需要真机走一遍：

1. 安装 `versionCode = N` 的旧包，发布 `N+1` 的清单与 APK，确认关于页显示新版本，且说明与 `CHANGELOG.md` 对应；
2. 下载完成后确认系统安装器被拉起，安装后的版本号正确；
3. 篡改 APK 一个字节但不更新清单哈希，确认提示校验失败且安装包被删除；
4. 用另一把签名密钥重签 APK，确认提示签名不一致并拒绝安装；
5. 在 API 26–27 设备上重复第 2 步，确认 `GET_SIGNATURES` 分支能读到签名；
6. 关闭「安装未知应用」权限，确认跳转设置页，授权返回后可直接安装而无需重新下载。
