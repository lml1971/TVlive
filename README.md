# 茂哥影视（MaogeTV）

电视 / 手机通用的直播 + 点播播放器。原生 Android（Java + Media3），**不包含任何 so 原生库，32 位与 64 位电视盒子都能安装**（最低 Android 5.0）。

- 直播内置源：`https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt`
- 点播聚合内置源：`https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/maoge.txt`
- 自定义直播 / 点播接口可在「设置」里修改，支持追加多条配置

## 功能

### 直播
- 自动识别 TXT / M3U / 单条 MP4、M3U8 源
- 节目分组 → 组内频道，频道同名多线路自动合并
- 遥控器：上下换台，左右换源，OK 频道列表，菜单重新加载，数字键直接跳台
- 手机：上下滑换台，左右滑换源，轻点呼出列表，双击切换画面比例
- 卡顿自动换源（缓冲超时 / 播放卡住），无源自动换台；所有频道失败时给出重试提示
- 支持 `地址|User-Agent=xxx&Referer=xxx` 形式的请求头

### 点播
- 启动异步扫描 `maoge.txt` 聚合里的全部 TVBox 配置，自动汇集可直接访问的 **CMS 接口**（JSON / XML），并本地缓存 6 小时
- 分类浏览、分页加载、单站搜索、跨配置聚合搜索
- 线路切换、选集、自动下一集
- 海报使用 Glide 加载并缓存
- JS 爬虫：内置 Rhino 解释器，实验性支持简单 `rule.search / rule.detail` 脚本（drpy ES Module 脚本需要 TVBox 专用引擎，会给出提示）
- PY 爬虫：接口会保留在站点列表里，但本版未内置 Python 运行时，选择时会提示改用 CMS 站点

### 通用
- 电视遥控器焦点导航 + 手机触屏双操作
- 矢量 logo（茂哥影视）、Android TV  Banner、Leanback 启动入口
- 全部资源自适应，手机竖屏/横屏均可使用

## 操作速查

| 场景 | 遥控器 | 手机 |
| --- | --- | --- |
| 换台 | 上 / 下（或 CH+/-） | 上下滑动 |
| 换源 | 左 / 右 | 左右滑动 |
| 频道列表 | OK / 信息键 | 轻点画面 |
| 重新加载直播源 | 菜单键 | 频道列表内操作 |
| 数字跳台 | 数字键（约 1.6 秒后跳转） | — |
| 画面比例 | 直播列表下方「画面」 | 双击画面 |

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
  VodActivity.java         点播聚合 / 站点 / 搜索
  VodDetailActivity.java   详情与选集
  PlayerActivity.java      点播播放器
  SettingsActivity.java    自定义接口
  LiveParser/Repository    直播源解析
  VodCatalog/CmsApi/CmsParser  TVBox 配置聚合 + CMS 接口
  JsSpider.java            Rhino JS 爬虫（实验）
  Players.java             Media3 播放器封装
```

## 说明

- 聚合配置里大量站点是 TVBox 的 `csp_` / `jar` / drpy 专用接口，无法在纯 Java 环境直接执行，已自动过滤；可用的 CMS 站点会被汇总展示。
- 所有源均来自网络，本项目只做播放器，不存储、不分发任何影视内容。
