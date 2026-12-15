# Android 界面约定

用仓库内的 [huashu-design](.agents/skills/huashu-design/SKILL.md) 做视觉方向探索和截图打磨。它以 Git 子模块固定上游版本。新检出时若缺少文件，先运行 `git submodule update --init --depth 1 -- .agents/skills/huashu-design`。当前已选 G 海报转盘，同方向细化沿用已确认的样式，逐屏比较 Android 实际画面。

修改界面、交互或设计验收用例时，使用仓库 Skill [Pocket Live UI](.agents/skills/pocket-live-ui/SKILL.md)。其中记录了银幕余光日夜配色与图标用色、可切换头图与续播、双列海报、分级按钮、圆环加载、四项悬浮导航、抽屉手势与全屏播放器对齐规则。更新设计约定时同步维护此 Skill。

发布正式版按 [发布与升级验收](docs/releasing.md) 验证签名、公开附件和旧版本应用内升级。

全界面审查时结合 [mobile-design-system](https://github.com/Ludi-Herry/mobile-design-system-skill) 的 Android 触控、窗口适配、表单和动效清单，核对共享控件及各页专用操作。
