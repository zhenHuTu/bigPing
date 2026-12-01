# 第三方声明

## 红果短剧原生播放协议（com.hongguotv.core 包）

`app/src/main/java/com/hongguotv/core/` 下的代码移植自 hongguoTV 项目（GPL-3.0-only），
含红果短剧 App 协议的纯 Kotlin 实现：匿名设备注册、V5 请求签名、播放模型解析、
媒体解密（Spade/CENC）与分段拉流。原作者著作权保留。

- 来源：hongguoTV（kotlin-tv/core 模块），2026-12-01 同步上游最新版
  （11-24「路径×签名」形态矩阵修复空响应；11-27 详情改 App 目录接口修复 vid 格式变更）
- 许可：GPL-3.0-only（见根目录 LICENSE）
- 上游签名协议本身源自以下 GPL-3.0 项目（据 hongguoTV 的 NOTICE）：
  - jackotom/hongguo-drama @ 92df757
  - aston314/hongguo-tv @ 9e7386f
  - N3urda/hongguoTV @ 18c37c2（原始基础 drpys @ 22261ad）
  - charlie901208/HGTV feat/phone-login 分支（DeviceRegister 等）

`app/src/main/java/com/example/bigping/hongguo/VideoDataSource.kt` 同样移植自
hongguoTV 的 app 模块（GPL-3.0-only）。

因集成上述 GPL 代码，本项目整体按 GPL-3.0 发布。
