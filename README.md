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
| 品牌 | 以作者头像美化生成的品牌图标，同步应用内、桌面与自适应图标 |
| 版本 | 版本号自 `v2.0.125` 起递增，`versionCode` 2325+，覆盖安装即可 |

## 支持的源格式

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
keystore/release.jks                     发布签名（别名 tvlivekey）
.github/workflows/build-release.yml      推送 main 自动构建并发布 APK
```

## 代码与 APK 简要说明

- **代码**：直播支持内置源、点播配置 `lives`、JS / PY 脚本三种来源；点播支持 CMS、
  drpy 规则、PY 爬虫与配置自带 `spider` jar。
- **远程配置**：包内不再硬编码任何直播 / 点播 / 脚本地址。内置接口与跑马灯内容远程下发，拉取策略与
  检查更新一致（多镜像并发测速、取最快可达线路），改配置无需升级版本；
  远程不可达且无缓存时没有可用源（空壳）。
- **地址加密**：包内的仓库 / 镜像 / 台标库地址以密文存放（循环异或 + Base64），运行时才还原；
  `builtin.txt` 里的值也可写成 `enc:<密文>`，加载时自动解密，明文配置照旧兼容。
  生成密文：
  ```bash
  python3 -c "import base64;k=b'MGTV#2026.SecK3y!';s='https://example.com/x';print('enc:'+base64.b64encode(bytes(c^k[i%len(k)] for i,c in enumerate(s.encode()))).decode())"
  ```
  站内「源诊断 / 详情诊断」里的接口地址已脱敏，截图外发不会暴露整条线路。
- **APK**：推送到 `main` 后 GitHub Actions 自动构建签名包，发布到 Releases：
  `v2.0.<release_number>` → `MaogeTV-v2.0.<release_number>.apk`（附 `SHA256.txt`）。
  升级请覆盖安装，需保持同一签名。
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
