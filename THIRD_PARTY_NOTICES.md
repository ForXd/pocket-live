# 参考与数据来源

推荐功能参考 LibreSpark/LibreTV 的 `src/lib/douban.ts`：
https://github.com/LibreSpark/LibreTV/blob/main/src/lib/douban.ts

豆瓣推荐列表直连网站的 `https://m.douban.com/rexxar/api/v2/`，剧情简介来自豆瓣条目及详情接口，海报使用返回的图片地址。网站接口可能变更或限流，使用本项目的开源许可不代表获得豆瓣内容的许可。

「剧集榜」和「动画榜」使用 [Bangumi 番组计划开放接口](https://bangumi.tv/dev) 的 `GET https://api.bgm.tv/v0/subjects` 和 `lain.bgm.tv` 封面。后端[源代码](https://github.com/bangumi/server)按 AGPL-3.0 开放。客户端只读取公开条目，无需注册或密钥。条目信息来自 Bangumi 贡献者，遵循[站点版权声明](https://bangumi.tv/about/copyright)和 [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)。应用按评分、类型和集数筛选，优先展示中文名，整理年份、分类和集数，长简介可能截短。详情页提供原条目与协议链接。海报等作品素材的权利归各自权利人所有。

两个平台只用于推荐和作品资料，不提供播放授权或播放地址。服务不可用时可重试或切换分类。

自动 HLS 过滤的分组思路及阈值参考 LibreTV（AGPL-3.0）的 `src/lib/m3u8.ts`：
https://github.com/LibreSpark/LibreTV/blob/main/src/lib/m3u8.ts

本项目采用 AGPL-3.0-or-later（见 LICENSE）。Android 实现仅处理完整、未加密、没有未知标签的点播列表，并维护过滤前后时间轴映射；多码率、独立音轨、加密、fMP4、直播等复杂流保持原样。自动规则属于启发式判断，默认关闭，可以在订阅页开启，下次播放生效。
