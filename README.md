# 茂哥影视（MaogeTV）

> 学习作品，仅供家庭自用，无广告、不收费、禁止传播。

电视 / 手机通用的直播 + 点播播放器，原生 Android（Java + Media3 + Chaquopy），
支持 32 位（armeabi-v7a / x86）与 64 位设备，最低 Android 5.0。

## 库文件结构

```
app/src/main/java/com/maoge/tv/          业务代码
  MainActivity.java                      首页
  LiveActivity.java                      直播播放 / 频道面板 / 遥控与触屏
  VodActivity.java                       点播：线路 → 源 / 分类 / 搜索
  VodDetailActivity.java                 详情与选集
  PlayerActivity.java                    点播播放器
  SettingsActivity.java                  自定义接口（内置地址隐藏）
  LiveRepository / LiveParser            直播源加载与解析（内置 / 配置 / 脚本）
  NanoHost / NanoHls                     nanoTV 插件直播源与本地 HLS 代理
  ServerLive / ConfigLives               服务端脚本 / 点播配置里的 lives
  SpiderHub / CmsApi / DrpySpider        点播接口调度（CMS / JS / PY / JAR）
  Players.java                           Media3 播放器封装
app/src/main/python/                     Python 运行时桥接脚本
app/src/main/res/                        布局、图标、字符串
keystore/release.jks                     发布签名（别名 tvlivekey）
.github/workflows/build-release.yml      推送 main 自动构建并发布 APK
```

## 代码与 APK 简要说明

- **代码**：直播支持内置源、点播配置 `lives`、JS / PY 脚本三种来源；点播支持 CMS、
  drpy 规则、PY 爬虫与配置自带 `spider` jar。所有接口地址均内置并隐藏，用户可留空使用默认源。
- **APK**：推送到 `main` 后 GitHub Actions 自动构建签名包，发布到 Releases：
  `v1.0.<run_number>` → `MaogeTV-v1.0.<run_number>.apk`（附 `SHA256.txt`）。
  升级请覆盖安装，需保持同一签名。

## 使用速查

| 场景 | 遥控器 | 手机 |
| --- | --- | --- |
| 换台 / 换源 | 上 下 / 左 右 | 上下滑 / 左右滑 |
| 频道列表 | OK | 轻点画面 |
| 切换直播源 | 列表下方「直播源」 | 「直播源」 |
| 画面比例 | 列表下方「画面」 | 双击画面 |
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
