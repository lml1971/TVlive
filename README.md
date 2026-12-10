# 茂哥影视（MaogeTV）

电视 / 手机通用的直播 + 点播播放器。原生 Android（Java + Media3），内置 Python 运行时，**同时支持 32 位（armeabi-v7a / x86）与 64 位电视盒子**（最低 Android 5.0）。

- 内置直播源与点播聚合源（地址已在界面与文档中隐藏）
- 自定义直播 / 点播接口可在「设置」里填写，留空即使用内置源，支持追加多条配置

## 功能

### 直播
- 直播源分为三类，互不混合，在直播界面「直播源」里分别选择：
  - **内置直播源**：内置 tv.txt + 自定义追加
  - **配置直播源**：点播配置里的 `lives`（外链 TXT/M3U、PHP 接口、PY/JS 脚本）
  - **脚本直播源**：设置里填写的 JS / PY 直播脚本；服务端型脚本（如 ysp-live）会在 App 内启动本地服务并读取 `/all.m3u`，nanoTV 插件型 JS 会自动改用同目录同版本 `.py`
- 自动识别 TXT / M3U / 单条 MP4、M3U8 源
- 支持自定义直播脚本（JS / PY）：脚本返回 TXT/M3U 文本或频道 JSON
- 节目分组 → 组内频道，频道同名多线路自动合并
- 遥控器：上下换台，左右换源，OK 频道列表，菜单重新加载，数字键直接跳台
- 手机：上下滑换台，左右滑换源，轻点呼出列表，双击切换画面比例
- 卡顿自动换源（缓冲超时 / 播放卡住），无源自动换台；所有频道失败时给出重试提示
- 支持 `地址|User-Agent=xxx&Referer=xxx` 形式的请求头

### 点播
- 线路（配置）与源（站点）两级缓存：**开机直接读取上次的线路与源，不重新扫描**
- 配置自动解包：支持 base64 / gzip / zip / JSONP / `{"data":"..."}` 包装的配置
- 加载失败的源自动跳下一个，线路全失效自动换线；当日失效源会被记住
- 仅在切换线路或点「刷新」时扫描该线路，扫描结果按线路缓存 6 小时
- 分类浏览、分页加载、单站搜索；线路切换、选集、自动下一集
- 播放器支持快进 / 快退 10 秒（按钮、左右方向键、媒体键），控制栏自动隐藏
- CMS：JSON / XML 苹果 CMS 接口
- JS / DRPY：内置 Rhino 引擎 + drpy 规则解析（host / 一级 / 二级 / 搜索）
- PY：内置 Chaquopy Python 运行时，可直接运行 TVBox py 爬虫（含 requests）
- JAR / CSP：加载配置自带的 `spider` jar（DexClassLoader），支持 TVBox 专用爬虫类
- 「清晰度」可随时切换线路，支持画面比例 / 分辨率适配
- 海报使用 Glide 加载并缓存

### 通用
- 电视遥控器焦点导航 + 手机触屏双操作
- 矢量 logo（茂哥影视）、Android TV Banner、Leanback 启动入口
- 全部资源自适应，手机竖屏/横屏均可使用

## 操作速查

| 场景 | 遥控器 | 手机 |
| --- | --- | --- |
| 换台 | 上 / 下（或 CH+/-） | 上下滑动 |
| 换源 | 左 / 右 | 左右滑动 |
| 频道列表 | OK / 信息键 | 轻点画面 |
| 切换直播源 | 直播列表下方「直播源」 | 「直播源」按钮 |
| 重新加载直播源 | 菜单键 | 频道列表内操作 |
| 数字跳台 | 数字键（约 1.6 秒后跳转） | — |
| 画面比例 | 直播列表下方「画面」 | 双击画面 |
| 点播快进/快退 | 左右方向键（控制栏隐藏时）/ 媒体键 | 底部 -10s / +10s 按钮 |

## 构建

推送到 `main` 后 GitHub Actions 自动构建签名 APK，并在 **Releases** 生成：

`v1.0.<run_number>` → `MaogeTV-v1.0.<run_number>.apk`

本地构建：

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease
```

签名文件为 `keystore/release.jks`（别名 `tvlivekey`），升级安装请保持同一签名。

## 结构

```
app/src/main/java/com/maoge/tv/
  MainActivity.java        首页
  LiveActivity.java        直播播放 + 频道面板 + 遥控/触屏
  VodActivity.java         点播：线路 → 源 / 分类 / 搜索
  VodDetailActivity.java   详情与选集
  PlayerActivity.java      点播播放器（控制栏自动隐藏 / 清晰度）
  SettingsActivity.java    自定义接口（内置地址隐藏）
  LiveParser/Repository    直播源解析 / 三源加载
  ConfigLives.java         解析点播配置里的 lives（外链 + 脚本）
  ServerLive.java          服务端型直播脚本（App 内本地服务 + /all.m3u）
  VodCatalog/CmsApi/CmsParser  TVBox 配置聚合 + CMS 接口
  SpiderHub.java           各类点播接口统一调度
  DrpySpider.java          drpy 规则引擎
  JarSpider.java           csp_/jar 加载器 + TVBox 兼容层
  PySpider.java            内置 Python 爬虫桥接
  JsSpider.java            Rhino JS 爬虫
  Players.java             Media3 播放器封装
app/src/main/python/       Python 运行时桥接脚本
```

## 说明

- `csp_` / `jar` 接口依赖配置根节点的 `spider` jar；若该 jar 使用私有内核/native 保护而无法加载，会给出明确提示。
- 依赖 drpy2 库内 `js:` 代码的规则无法在纯 Java 引擎执行，会提示改用其他源。
- 所有源均来自网络，本项目只做播放器，不存储、不分发任何影视内容。
