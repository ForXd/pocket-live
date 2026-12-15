# 首页榜单与分类切换

## 从首页直接选榜

旧版更换榜单要发现「热门」旁的小箭头，打开抽屉，选榜后再点「应用」。现在常用榜单只需点一次。还没想好看什么时，可以点「全部榜单」浏览完整目录，再点一次选中。

| 想看的内容 | 怎么操作 |
| --- | --- |
| 高分剧集 | 在「剧集」下点「豆瓣高分」或「9分佳作」 |
| 近期电影 | 点「电影」，再点「最新」 |
| 其他地区和题材 | 横滑榜单条，或点「全部榜单」后选择 |
| 刚刚看过的榜单 | 直接切回「剧集」或「电影」，两边各自保留本次选择 |
| 重新请求当前榜单 | 下拉刷新，或点「全部榜单」标题旁的刷新按钮 |
| 调整已加载作品的顺序 | 在「全部榜单」底部选择排序。「重置」恢复当前类型的热门和默认顺序 |

## 设计参考

- [YouTube 的首页主题入口](https://blog.youtube/news-and-events/giving-you-more-control-over-homepage/)把探索主题放在首页，用户向上回看时也能再次找到入口。Pocket Live 将常用选项放在头图上方，滚动浏览时随页头收起，回看时重新出现。
- [Android 的标签页](https://developer.android.com/develop/ui/compose/components/tabs)用于切换相关页面，[筛选标签](https://developer.android.com/develop/ui/compose/components/chip)用于改变内容范围。首页保留「推荐／分类／直播」的下划线，把「剧集／电影」放在独立的双选控件中。榜单名称用高亮底色、字重和读屏选中状态标明当前选择。
- 横滑榜单条只移动标签，滑动海报区才翻页。固定的「全部榜单」入口让用户无需先学会横滑。放大字号时控件分行，完整目录按可用宽度调整列数。宽屏左侧常驻目录，各分组的位置固定。

## 数据和恢复

首页的 16 个剧集选项和 10 个电影选项均来自豆瓣。剧集中的 6 个高分榜会复核评分人数和最低分数。电影的同名分类沿用豆瓣电影片单。两类结果各自缓存，缓存键包含类型和榜单名。

最近 4 个非空榜单只存在内存中，保留已合并的作品和分页进度，超过 5 分钟重新获取。手动刷新直接请求数据。连续切换时取消旧请求，只有当前请求可以写回结果。空列表或请求失败时仍可切换榜单。打开作品后再加载简介，点「搜索片源」才访问用户启用的来源。

## 复测要点

1. 用 `SeriesChartTest` 检查全部榜单的请求地址、筛选门槛、去重、分页和缓存过期。
2. 用 `SeriesChartDeviceTest` 检查直接切榜、跨类型选择、重试、快速切换、简介和搜索。复测 320dp 双倍字号、360dp、短横屏、宽屏、日夜主题和关闭动画。
3. 用 `HomeBrowseDeviceTest`、`DiscoverySortDeviceTest`、`DiscoveryRecoveryTest` 和 `BrowseMotionDeviceTest` 检查手势、排序、返回位置、刷新与回顶。
4. 用 `scripts/device-test.sh RecommendationLiveDeviceTest,DiscoveryDeviceTest#liveDoubanAndCoverDecode -e liveHomeFeeds true` 检查实时片单、高分榜翻页、海报解码与作品简介。实时数据可能随时间和网络环境变化。
