# Pocket Live 0.76.0 交互与弱网验证

启动波、导航、按钮和播放器控件采用黑白银灰，海报和视频保留原色。夜间以银白突出主操作，日间用近黑色。选中状态同时配合实心图标、勾选和滑块位置。

## 从首页接着看

推荐头图下方优先显示最近一部可续播的点播作品。选择记录时按作品去重，最新一集已看完时不会把旧集顶回来。已停用的来源、成人来源和直播都不展示。关闭“设置 → 首页续播”会隐藏这张卡片，原有观看记录保留。搜索建议来自已加载的片名和用户允许保存的搜索词，输入过程不会逐字向订阅源发起搜索。

头图右上角可以换一部，左右拖动仍然切换推荐、分类和直播。320dp 宽且系统字号为两倍时，头图优先保留片名，续播卡片把集数和时间分行显示。宽屏可在左侧直接筛选。日夜模式各检查 36 个页面与弹窗，另测系统动画关闭时的底栏、换片与列表操作。

## 点播与直播

点播支持滑动浏览当前线路的剧集、定位当前集、快捷调速和切换流畅优先。缓冲秒数表示播放位置之后已经缓冲的时长。直播的“最近看过”按当前来源的频道列表匹配，换台沿用当前全屏和暂停状态。测试以新频道地址、首帧和播放器状态共同确认切换完成。

## 受控网络下的实测

在 Android API 37 模拟器上使用本地 MockWebServer。限速对照使用 v0.75.0 和本版的 HLS 预取实现，发送同一份 40 KiB 分片，每 500 毫秒发送 8 KiB。计时从播放器请求已开始预取的分片起算。两轮的分片请求数均为 1。

| 指标 | 0.75.0 | 0.76.0 |
| --- | ---: | ---: |
| 首次读到分片数据 | 2,001 毫秒 | 小于 1 毫秒 |
| 完整读完分片 | 2,001 毫秒 | 2,004 毫秒 |

本次测量显示播放器能更早拿到已到达的字节。它不衡量点击播放到首帧的耗时，公网效果取决于片源、吞吐量和设备解码能力。

- 在支持范围请求的测试源上，中途断开连接后，播放器从第 44,180 字节继续读取。
- 在另一条高延迟轨迹上，同一版本关闭预取时重新缓冲 1 次，开启时为 0 次。只对符合条件的静态、未加密、完整 HLS 点播分片预取。直播、自适应多码率、加密或分段范围请求沿用原始加载路径。
- 20 轮播放与切换压力测试中，56 个播放器均已释放，结束时活动媒体请求和换源探测请求均为 0。

## 复测

按 [README 中的本地构建步骤](../README.md#本地构建) 安装测试包并设置 `ANDROID_SERIAL`，然后在独立模拟器上运行以下命令。慢速分片测试输出当前实现的首读与完整读取时间，跨版本测量须使用对应版本的预取实现。

```sh
scripts/device-test.sh UiLayoutDeviceTest -e designCapture true -e appearance dark
scripts/device-test.sh UiLayoutDeviceTest -e designCapture true -e appearance light
scripts/device-test.sh UiLayoutDeviceTest -e designCapture true -e resumeOnly true
scripts/device-test.sh LaunchArtworkDeviceTest,SwitchAppearanceDeviceTest
scripts/device-test.sh HomeBrowseDeviceTest,SearchUiDeviceTest,LibraryActionsDeviceTest
scripts/device-test.sh LiveDeviceTest,PlayerLayoutDeviceTest,PlaybackGestureDeviceTest
scripts/device-test.sh PlaybackPrefetchDeviceTest,PlaybackResilienceDeviceTest,NetworkShutdownDeviceTest
```
