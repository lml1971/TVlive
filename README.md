<p align="center">
  <img src="docs/banner.png" alt="茂哥影视 MaogeTV" width="100%">
</p>

<h1 align="center">茂哥影视（MaogeTV）</h1>

<p align="center">
  <img src="docs/logo.png" width="96" alt="品牌 Logo">
</p>

> 学习作品，仅供家庭自用，无广告、不收费、禁止传播。

电视 / 手机通用的直播 + 点播播放器，原生 Android（Java + Media3 + Chaquopy），
支持 32 位（armeabi-v7a / x86）与 64 位设备，最低 Android 5.0。

当前版本 **v2.0.x**：在原 v1 基础上扩展了直播 / 点播源格式兼容，重构频道墙与播放信息层，
并启用全新品牌图标。

## v2 新增

| 模块 | 新增内容 |
| --- | --- |
| 直播源格式 | 新增 JSON 源（`lives` 数组、分组映射、扁平映射、二维数组）；M3U 支持 `#EXTHTTP` / `#EXTVLCOPT` 请求头；TXT 支持 `#genre#` 分组与 GBK 编码 |
| 点播订阅格式 | 兼容 CatVodOpen / TVBox 的 `{"video":{...}}` 外层包装、字符串化 `sites`、裸站点数组与 XML 站点配置 |
| 点播接口 | 分类、列表、详情统一识别 `video` 信封，减少接口适配差异 |
| 频道墙 | 台标卡片、分组频道数、多源角标、正在播放指示、分组 / 频道总数统计 |
| 播放信息层 | 顶部 OSD 增加频道台标与「直播」角标 |
| 品牌 | 统一应用内、桌面与自适应图标 |
| 版本 | 版本号自 `v2.0.125` 起递增，`versionCode` 2325+，覆盖安装即可 |

## 支持的源格式

内置直播源按 **WebViewTV频道 → 茂哥直播 → 脚本源（央视频）** 排列；WebViewTV频道仅保留央视、国家、卫视三个分组。

- **直播**：TXT（`频道名,地址`，支持 `#genre#` 分组与多线路）、M3U（`tvg-name` /
  `group-title` / `tvg-logo`、`#EXTGRP`、请求头）、JSON（TVBox `lives`、分组对象、扁平对象、数组）、
  单条 m3u8 播放列表。
- **点播**：CMS 接口（JSON / XML）、TVBox 与 CatVodOpen 配置（含 `video` 包装、`sites` 为对象 / 数组 /
  字符串、XML 站点）、drpy JS 规则、Python 爬虫、配置自带 `spider` jar、CSP 专用接口。
- **点播聚合订阅**：JSON 数组、`{"urls":[...]}`、纯文本每行一条（支持 `名称,地址` 与注释）。

## 库文件结构

```
app/src/main/java/com/maoge/tv/          业务代码
  MainActivity.java                      首页
  LiveActivity.java                      直播播放 / 频道墙 / 遥控与触屏
  VodActivity.java                       点播：线路 → 源 / 分类 / 搜索
  VodDetailActivity.java                 详情与选集
  PlayerActivity.java                    点播播放器
  SettingsActivity.java                  自定义接口（内置地址隐藏）
  LiveRepository / LiveParser            直播源加载与解析（TXT / M3U / JSON）
  VodCatalog / CmsParser                 点播配置与 CMS 解析（含 video 包装 / XML）
  NanoHost / NanoHls                     nanoTV 插件直播源与本地 HLS 代理
  ServerLive / ConfigLives               服务端脚本 / 点播配置里的 lives
  SpiderHub / CmsApi / DrpySpider        点播接口调度（CMS / JS / PY / JAR）
  Players.java                           Media3 播放器封装
app/src/main/python/                     Python 运行时桥接脚本
app/src/main/res/                        布局、图标、字符串
docs/                                    README 品牌图（banner / logo）
keystore/release.jks                     发布签名文件
.github/workflows/build-release.yml      推送 main 自动构建并发布 APK
```

## 代码与 APK 简要说明

- **代码**：直播支持内置源、点播配置 `lives`、JS / PY 脚本三种来源；点播支持 CMS、
  drpy 规则、PY 爬虫与配置自带 `spider` jar。
- **远程配置**：直播、点播、脚本与公告支持远程下发，改配置无需升级版本；
  WebViewTV频道使用固定公开快照，远程不可达且无缓存时，对应接口暂不可用。
- **地址保护**：包内敏感配置以密文存放，远程配置值支持 `enc:<密文>`，加载时自动解密；
  密钥和生成方式不在公开文档中提供。站内诊断只展示脱敏地址，避免截图暴露完整线路。
- **APK**：推送到 `main` 后 GitHub Actions 自动构建签名包，发布到**公开发布库**
  `lml1971/TVlive-release` 的 Releases（源码库已转私有，匿名用户读不到私有库的
  Release API 与安装包地址）：`v2.0.<release_number>` → `MaogeTV-v2.0.<release_number>.apk`
  （附 `SHA256.txt`、`latest.json`）。升级请覆盖安装，需保持同一签名。
  工作流需要私有源码库里的 `secrets.PUBLISH_TOKEN`（对公开库有 `contents: write`）。
- **自动更新**：客户端优先读发布库最新 Release 里的 `latest.json`（走镜像，不受
  `api.github.com` 每小时 60 次的限流影响），失败再退回 GitHub API。
- **历史版本**：v1 发布仅保留 `v1.0.100`，其余 `v1.0.*` 由工作流自动清理。

## 使用速查

| 场景 | 遥控器 | 手机 |
| --- | --- | --- |
| 换台 / 换源 | 上 下 / 左 右 | 上下滑 / 左右滑 |
| 频道墙 | OK | 轻点画面 |
| 切换直播源 | 频道墙下方「直播源」 | 「直播源」 |
| 画面比例 | 频道墙下方「画面」 | 双击画面 |
| 点播快进 / 快退 | 左右方向键 | 底部 ±10s |

## 构建

```bash
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk17
./gradlew assembleRelease
```

## 声明

- 本项目为学习作品，仅供家庭自用，无广告、不收费、禁止传播。
- 所有内容均来自网络，本项目只做播放器，不存储、不分发任何影视内容。
