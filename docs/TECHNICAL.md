# 狍子多屏应用坞 · paozidocker（技术与开发文档）

> 面向开发者 / 排查问题的技术说明；普通用户请看仓库首页的 [README](../README.md)。

![Android 12](https://img.shields.io/badge/Android-12%20%2F%20SDK%2032-brightgreen)
![minSdk 26](https://img.shields.io/badge/minSdk-26-blue)
![no root](https://img.shields.io/badge/root-not%20required-success)
![license MIT](https://img.shields.io/badge/license-MIT-black)
[![release](https://img.shields.io/github/v/release/anro666/paozidocker?label=download%20apk)](https://github.com/anro666/paozidocker/releases/latest)

零跑车机副驾屏的应用坞：把图标网格投到副驾屏（display 3），点图标就在那块屏上打开应用；
另有一个常驻悬浮球形态，点开是半屏应用面板。全程 AOSP 公开 API，不需要 root、不需要电脑、不需要系统签名。

| 项目 | |
|---|---|
| 包名 | `com.c11.dock` |
| 实测 | 悬浮球：C16 / C11 / D19；隐藏侧栏：仅 24 款 C11（8295） |
| 测试环境 | 24 款 C11，Android 12 / SDK 32，display 3 = 副驾屏 1920×720 |
| 依赖 | 公开 API；部分功能依赖 USB 调试（见下） |
| 许可证 | [MIT](LICENSE) |

> **⚠️ 不少功能依赖 USB 调试**
>
> 有几项能力是借**本机 adb 通道**（`127.0.0.1:5555`，连车机自己的 `adbd`）完成的。
> 前提是车机上**至少允许过一次 USB 调试**（建议勾「始终允许使用这台计算机进行调试」），否则下面这些点了没反应：
>
> | 功能 | 实际执行的命令 |
> |---|---|
> | 隐藏 / 恢复副屏右侧侧栏 | `appops set <侧栏包> SYSTEM_ALERT_WINDOW deny` / `allow` |
> | 面板的 `←` 返回键 | `input -d 3 keyevent 4` |
> | 悬浮窗授权（「获取USB调试权限」） | `appops set com.c11.dock SYSTEM_ALERT_WINDOW allow` |
> | 无障碍授权（「获取USB调试权限」） | `settings put secure enabled_accessibility_services "…/NavService"` |
>
> 车机若把「显示在其他应用上层」「无障碍」两个系统设置页都拦掉（提示「您的车辆不支持此功能」），
> 这两项只能靠 adb 打开。
>
> 走公开 API 的部分——应用投放、悬浮球窗口、自定义图标、毛玻璃、全屏——**不需要 adb**。

> An app dock for **Leapmotor** passenger displays (tested on C16 / C11 / D19). Icons are launched onto
> display 3 via `setLaunchDisplayId()`; it also ships a floating ball overlay and a ~390-line adb client
> talking to the car's own `adbd` over loopback. Public APIs only — no root, no vendor SDK.

⚠️ 个人自用项目，与零跑 / Leapmotor 无任何关联，未获授权或背书。改车机设置、装第三方启动器有风险，
自行评估、自负后果。详见文末「免责声明」。

**快速跳转**：[安装](#安装) · [使用](#使用) · [侧栏](#副屏右侧那条侧栏24-款-c11-8295-实测) ·
[adb 通道](#app-内建的-adb-通道localadb) · [为什么可行](#为什么可行) · [已知限制](#已知限制) · [版本记录](#版本记录)

## 功能

- **副屏坞**：整块屏的图标网格，点图标同屏打开；长按看应用装在哪个分区。
- **常驻悬浮球**：副屏上一个圆球，点开半屏面板；大小 4 档、透明度 4 档。
- **自定义图标**：系统文件管理器选图 → 圆形取景（拖动 / 缩放）→ 存成球图标，历史最多 12 张。
- **面板毛玻璃**：`FLAG_BLUR_BEHIND` 模糊身后的应用；可染黑玻璃 / 白玻璃，也可切纯色。
- **全屏 / 缩小**：面板一键铺满副屏，同一键变回半屏，全程保持毛玻璃。
- **返回 / 主页键**：补副屏没有系统导航栏的洞。
- **杀进程**：主界面和悬浮球面板（垃圾桶图标）都能一键关掉副屏当前应用；系统应用弹确认后再杀。
- **自定义应用清单**：默认只显示个人安装应用，也可自由勾选任意应用（含系统应用）放进坞和面板。
- **一键授权**：一个按钮依次搞定 USB 调试、悬浮窗、无障碍，并实时显示授权状态。
- **隐藏侧栏**：撤掉厂商侧栏的悬浮窗权限（仅 24 款 C11 实测）。

## 安装

1. 到 [Releases](https://github.com/anro666/paozidocker/releases) 下载最新 APK。本地构建产物名是
   `狍子多屏应用坞-1.61.apk`；GitHub 的资产名只接受 ASCII，所以页面上显示中文名、实际下载到的文件叫
   `paozidocker-1.61.apk`，是同一个包。
2. 拷进车机（U 盘、车机文件管理器、手机传都行），点开安装。
3. 装完打开第一页，点一下「获取USB调试权限」，按提示允许一次 USB 调试（首次弹「允许 USB 调试吗」点允许）：
   会把本应用公钥写进系统 `adb_keys`，同时开好悬浮窗和无障碍；以后重启车机直接连，不再弹授权窗。
   只投放、只用坞可以先跳过。

同一把密钥签名，装新版直接覆盖旧版，悬浮球设置和图标历史都保留。

装完在应用列表里看不到它：

```bash
adb shell pm install-existing --user 10 com.c11.dock
```

## 使用

1. 主屏打开「狍子多屏应用坞」。
2. 选 `display 3`（默认自动选中副驾屏）。
3. 点通栏蓝色的「投到所选屏」。
4. 副屏出现坞 → 点图标，应用就在副屏打开。

坞顶部有「筛选」「刷新」「关闭」，长按图标底部会显示它装在哪个分区。
主界面左侧分三栏，点哪个只显示哪一栏。

### 两种形态

| | Activity 坞 | 常驻悬浮球 |
|---|---|---|
| 入口 | 投一次，占满副屏 | 副屏一个圆球，可拖位置 |
| 生命周期 | 与目标应用抢前台，切走会被盖住 | overlay 窗口，常驻在应用之上 |
| 点开 | — | 半屏应用面板 |
| **能否输入文字** | 能 | **不能**：overlay 抢不到焦点，弹不出输入法 |
| 适合 | 长时间当桌面用 | 临时切应用、当快捷入口 |

两者互不影响，可同时开。悬浮球是前台服务（有常驻通知），开机时若开着会自动拉起。

### 悬浮球外观

紧挨开关下面两行档位，点完立即生效（服务收到 `ACTION_REFRESH` 就地 `updateViewLayout`），位置不丢：

| 档位 | 值 | 说明 |
|---|---|---|
| 大小 | 96 / 128 / 160 / 200 px | 按副屏像素算，不受坞的缩放系数影响 |
| 透明 | 100% / 85% / 70% / 50% | 走窗口 `LayoutParams.alpha`，连描边一起变淡 |

「图标」那行点「选择图片」走系统文件管理（`ACTION_OPEN_DOCUMENT`，不需要存储权限），
选完进**圆形取景**：拖动移动、滑块或双指缩放，圆内就是球上看到的内容，四角会裁掉。
换过的图留在 `files/ball_icons/`，下方圆形缩略带是历史（点一下切回去、长按删掉，最多 12 张）。
没换过时用内置图标 `res/drawable-nodpi/ball.png`。

悬浮球挂在「第 1 节选中的那块屏」，换屏需先关闭再开启；这块屏不允许第三方悬浮窗会 toast 并回退主屏。

### 面板背景

默认毛玻璃：窗口加 `FLAG_BLUR_BEHIND` + `setBlurBehindRadius(26dp)`，让系统模糊面板身后的应用。

```java
lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
lp.setBlurBehindRadius(dp(26));
```

只在系统开了 `window_blur` 时有效；ROM 关掉的话 flag 被**静默忽略**，看起来就是半透明纯色。

flag 是**恒定加上**的，不做「先探测再决定」：`WindowManager.isCrossWindowBlurEnabled()` 底层是
`CrossWindowBlurListeners` 异步订阅系统设置，进程刚起来时一律返回 `false`，
拿它当开关会在服务重启时把开着模糊的车机误判成不支持，毛玻璃就真的没了（1.19 修的正是这个）。
主界面那行状态只是提示，读到「模糊据系统而定」也不代表不能用。

```bash
adb shell settings get global window_blur_enabled    # 1 = 开
adb shell settings put global window_blur_enabled 1  # 打开（部分 ROM 需重启 SystemUI）
```

「玻璃色」只换盖在模糊层上的蒙版，模糊照旧：

| 选项 | 蒙版底色 | 说明 |
|---|---|---|
| 黑玻璃 | `0x0B0E12` | 默认，深色底 |
| 白玻璃 | `0xEFF3F8` | 文字自动转深色（`DockView` 的 `fg` / `dim` 跟着走） |
| 自动 | 同上二选一 | 跟系统深浅色：`uiMode` 的 night 位为暗则黑、为亮则白 |

上面的 `0xA8` 是默认的不透明度，现在由「透明度」那根进度条决定：

```java
int a = Math.round(255f * (100 - Prefs.panelTransparency(ctx)) / 100f);
bg.setColor((a << 24) | (light ? 0xEFF3F8 : 0x0B0E12));
```

进度条 0–90，默认 34（即 66% 不透明）。拖的时候只换蒙版，窗口不重建，
副屏上开着的面板会跟着实时变。
毛玻璃是窗口 flag，改完不能就地换，已打开的面板会自动收起，再点球才是新样式。

### 全屏 / 缩小

面板标题栏 `←` 后面那个键：点一下铺满整块副屏，同一键立刻变成缩小图标，
四角朝外 = 全屏（`ic_full`）、四角朝内 = 缩小（`ic_shrink`），颜色跟前景色走。

只改 overlay 窗口宽高再 `updateViewLayout`，**不动窗口 flags**，所以全屏后仍是毛玻璃。
全屏时圆角和内边距归零，网格按新宽度重算列数。

**默认打开方式**（1.34 起）：设置 →「4. 应用面板」→「打开方式」可选 **小窗 / 全屏**（默认小窗，
`Prefs.panelDefaultFull`）。`openPanel()` 建好窗口后按这个偏好决定要不要立刻 `setPanelFull(true)`，
面板里那个图标随时可以再切。

### 返回 / 主页键

副屏没有系统导航栏，点开应用后没法返回。两者标题栏都有 `←` 和 `⌂`。

**`←` 走 adb**（1.16 起）。无障碍的 `performGlobalAction(GLOBAL_ACTION_BACK)` 底层只往 display 0
注入按键，按下退掉的是主屏应用，副驾屏不动。能指定屏幕的只有 shell：

```bash
input -d 3 keyevent 4      # KEYCODE_BACK，只作用于 display 3
```

按之前先读 `dumpsys window displays` 里该屏的 `mCurrentFocus`：

1. 前台已是 `com.leapmotor.copilotshowapp`（副屏初始界面）→ 什么都不发，顺手收起面板，避免把副屏退黑；
2. 否则注入 BACK，退的是副屏上那个应用自己。

adb 不通时不发任何返回，只 toast 命令与原因，不会误退主屏应用。

**`⌂` 既不能发全局 HOME、也不能给副屏投 HOME 键**：

- `GLOBAL_ACTION_HOME` 只作用主屏（1.9 起就不用它了）
- `input -d 3 keyevent 3` 更糟：副屏没注册 home activity，键按下去当前任务被清掉、没人接管，
  整块屏**直接黑掉**（1.22 踩过这个坑）
- 进程内 `startActivity` + `setLaunchDisplayId(3)` 会被 Android 10 的后台启动限制吃掉：
  命令照发、不报错、界面不动，看起来就是「只关掉了面板」（1.21 及更早）

1.23 起走 adb 直接把那块屏的桌面拉起来：

```bash
cmd package resolve-activity --brief com.leapmotor.copilotshowapp   # 取 包/Activity，结果缓存
am start --user 10 --display 3 -a android.intent.action.MAIN \
  -c android.intent.category.LAUNCHER -p com.leapmotor.copilotshowapp
```

`am start` 是 shell 身份、显式指定 display，不受后台启动限制。`⌂` 因此和 `←` 一样依赖 adb；
adb 不通时退回进程内启动，再不行只 toast 原因。包名换了就改 `NavService.PASSENGER_PKG` 一处。

**`--user` 必须挨个试**（1.26 起）：副驾屏的 UI 跑在 `user 10`，而 shell 里 `--user current`
指的是「当前前台用户」，开机后常常还是 0 —— 于是桌面被起在了另一个用户下，
命令返回成功、那块屏照样全黑。现在的顺序是「本进程自己所在的用户 → 10 → 0」，
`NavService.userCandidates()` 生成，`Process.myUid() / 100000` 就是自己那个 user。

试之前先查这个 user 下装没装，没装就跳过（`userHasPkg()`）：

```bash
pm list packages --user 10 com.leapmotor.copilotshowapp
```

只认「明确读到 `package:com.leapmotor.copilotshowapp`」才去起；命令不支持或输出读不懂时
一律当作装了，宁可多试一次也不误筛。这样在只有 user 0 的机器上，`--user 10` 根本不会被发出去 ——
既不会白报错，也不会因为给别家用户起 Activity 把整机切过去。

试之前先查这个 user 下装没装，没装就跳过（`userHasPkg()`）：

```bash
pm list packages --user 10 com.leapmotor.copilotshowapp
```

只认「明确读到 `package:com.leapmotor.copilotshowapp`」才去起；命令不支持或输出读不懂时
一律当作装了，宁可多试一次也不误筛。这样在只有 user 0 的机器上，`--user 10` 根本不会被发出去 ——
既不会白报错，也不会因为给别家用户起 Activity 把整机切过去。

**命令成功但屏还是黑**：这块屏要**收到一次输入事件**才会真正绘制，
手动表现就是「把侧边栏点开、再点一下屏就好了」。所以补发一次唤醒 + 轻点：

```bash
input -d 3 keyevent 224          # KEYCODE_WAKEUP
input -d 3 tap 960 240           # 屏幕正中偏上，桌面上多半没有可点控件
```

坐标按那块屏的真实分辨率算（`Display.getRealSize`），拿不到就按 1920x720 估。

**但这条路只挂在「拯救副屏桌面」上，不挂 `⌂`**（1.28 起）：

| 入口 | 方法 | 补输入事件 |
|---|---|---|
| `⌂` / 坞的 home 键 | `NavService.home()` | 否 —— 只是切前台，不该往屏上发键和点 |
| 设置页「恢复副屏桌面」 | `NavService.rescue()` | 是 |

两者共用 `bringBack(c, displayId, poke)`，只有 `poke = true` 时才走 `wake()`；
救屏时也不做「已经在桌面上就 NOOP」的早退 —— 屏可能黑着，前台包名却是对的。

### 副屏被投黑了怎么救

万一那块屏真的空了（一个焦点窗口都没有，连重启车机都回不来），到第一页「5. 副屏桌面」
（1.37 起从第二页挪回第一页），那里有三个独立按钮（1.35 起）：

| 按钮 | 做什么 | 对应方法 |
|---|---|---|
| **恢复副屏桌面** | `am start --display` + 唤醒 + 轻点拉回 copilotshowapp，同时把 `SYSTEM_ALERT_WINDOW` 放回 allow（侧栏一起回来） | `NavService.rescue()` |
| **隐藏侧栏** | `appops set … SYSTEM_ALERT_WINDOW deny`；点之前先弹一个大字提醒框（仅 C11 测试 / 重启可能黑屏 / 打开「隐藏侧栏专用开机自检」或点「恢复副屏桌面」救回） | `setBar(true)` |
| **隐藏侧栏专用开机自检** | 开关（默认关）：悬浮球启动 5 秒后恢复副屏桌面，再过 3 秒重新隐藏侧栏 | `FloatBallService` + `NavService.rescue()` + appops deny |
| **恢复侧栏** | `appops set … SYSTEM_ALERT_WINDOW allow` | `setBar(false)` |

1.35 删掉了「只拉桌面」那个按钮（实测没效果，反正真正有效的是连侧栏一起恢复）和按状态猜的
「打开 / 关闭侧栏」（只剩一个按钮时命中过 bug，状态栏刷出一大串 adb 返回代码）。现在两个侧栏按钮
各管一个方向；adb 输出也会截短到前 4 行 / 200 字。失败会把 adb 的原始输出贴在状态栏里。

**「隐藏侧栏专用开机自检」**（1.36 起，开关在「隐藏侧栏」下面，默认关）：开启后悬浮球服务起来
**5 秒**先执行一次「恢复副屏桌面」（`NavService.rescue`：侧栏权限放回 allow + 拉桌面 + 唤醒轻点），
**再过 3 秒**重新执行「隐藏侧栏」（`appops … deny`）。这样隐藏侧栏后重启车机不会黑屏，侧栏也保持隐藏。
早期版本 2.5 秒就调 adb，会抢在开机 USB 授权前导致拿不到授权（1.34 因此删过），现在延到 5 秒，
5 秒内仍没授权的话该次自检会失败并弹 toast，侧栏保持原样。

### 副屏左侧那条侧边栏不见了

那条 `NavBarWindow` 不是系统栏，是 `com.leapmotor.copilotshowapp` 自己用
`SYSTEM_ALERT_WINDOW` 叠的一个普通悬浮窗：

```text
Window{f338e41 NavBarWindow}: mDisplayId=3  package=com.leapmotor.copilotshowapp
  mAttrs={(0,0)(160xfill) gr=END ... ty=APPLICATION_OVERLAY}  appop=SYSTEM_ALERT_WINDOW
```

所以 appops 一 deny，整条侧栏就没了，而且不影响那个应用自己的界面。恢复只要把权限放回 allow：

```bash
adb shell appops set --user 10 com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW allow   # 恢复
adb shell appops set --user 10 com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW deny    # 关掉（立即生效）
```

1.29 起「恢复副屏桌面」会先做这一步再拉桌面、补输入事件；也可以点旁边的「恢复侧栏」单独执行。
`NavService.restoreNavBar()` 写完会回读 `appops get` 确认真的变成 `allow`，ROM 忽略这条命令时能看出来。

`NavService.topPackageOn()` 的返回值因此是三种含义：包名 = 有前台、
空串 = 这块屏空着、`null` = adb 读不到。

### 缩放

车机 dpi 偏低，默认 **2.0×**。主界面和副屏坞是两套独立缩放，各有 1.5× / 2.0× / 2.5× / 3.0× 四档：

- 主界面缩放：只影响控制面板（改完立即重建界面）
- 副屏坞缩放：只影响副屏上的坞（改完自动关掉再重新投放）

缩放也影响网格列数（放大 → 列数减少）。

### 悬浮窗 / 无障碍授权

有的车机把「显示在其他应用上层」和「无障碍」两个系统页都拦掉，点「系统页」只提示
「您的车辆不支持此功能」。对应行上有 adb 入口：

| 项目 | 命令 | 判定依据 |
|---|---|---|
| 悬浮窗 | `appops set <包> SYSTEM_ALERT_WINDOW allow` | `Settings.canDrawOverlays()` 为 true |
| 无障碍 | 写 `enabled_accessibility_services` + `accessibility_enabled 1` | `NavService.enabled()` 为 true |

两者都**按用户存**，而这套 UI 跑在副驾那个 user 上，所以会依次试「当前用户 → `--user 10` → `--user 0`」，
哪次让状态真的变了算成功；失败会打印 adbd 原始输出，方便拿同一条命令去电脑上复核。
动的还是系统那两个开关，只是不依赖被 ROM 藏起来的设置页。

### 应用列表筛选

车机的分区和「系统应用」不是一回事：这台车的 QQ 音乐、哔哩哔哩也塞在 `/system` 里，
只看分区会误杀，所以再叠一层包名判断。

| 路径 | 里面是什么 |
|---|---|
| `/data/app` | 自己装的 |
| `/product/app`、`/oem/app` | 车机预装、面向用户的应用 |
| `/system`、`/system_ext`、`/vendor`、`/odm`、`/apex` | ROM 组件 **和** 被塞进来的第三方预装，混在一起 |

三档：**仅第三方**（只列 `/data/app`）、**含自带**（默认，ROM 分区里排除 `com.android.*`、
`com.leapmotor.*`、`com.qualcomm.*` 这类组件，QQ 音乐、哔哩哔哩正常显示）、**全部**。
排序固定「自己装的 → 车机预装 → 系统组件」，组内按拼音；自带图标右上角有淡色角标。

## 副屏右侧那条侧栏（24 款 C11 8295 实测）

它不是系统栏，而是 `com.leapmotor.copilotshowapp` 叠的一个普通悬浮窗：

```
Window #36 Window{f338e41 NavBarWindow}: mDisplayId=3
  package=com.leapmotor.copilotshowapp   appop=SYSTEM_ALERT_WINDOW
  mAttrs={(0,0)(160xfill) gr=END ... ty=APPLICATION_OVERLAY}
```

`ty=APPLICATION_OVERLAY` + `appop=SYSTEM_ALERT_WINDOW`，所以撤掉这个 appop 就整条消失，
不影响那个应用自己的界面：

```bash
adb shell appops set com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW deny    # 关掉，立即生效
adb shell appops set com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW allow   # 恢复
```

appops 重启后保留。1.37 起「隐藏侧栏 / 恢复侧栏」和「隐藏侧栏专用开机自检」都在 **第一页「5. 副屏桌面」**，
拆成两个独立按钮，旁边实时显示状态（读 `AppOpsManager`，不连 adb 也能看）；点「隐藏侧栏」会先弹
一个大字提醒框：仅在 C11 上测试过，其他车型未验证；重启车机后副屏可能黑屏并无法显示原生桌面，
请打开下方「隐藏侧栏专用开机自检」，或点「恢复副屏桌面」即可恢复。

> ⚠️ 只在 **24 款 C11（8295 / Android 12）** 实测。C16 / D19 没验证过：有的车型副屏根本没有这条栏，
> 有的栏可能换了包名 —— 换掉命令里的包名再试，或者干脆不点，投放和悬浮球不受影响。

走过的弯路（1.6 已从代码删干净）：`policy_control` 只管 SystemUI 的栏；
`setLaunchBounds` + `FREEFORM` 被 ROM 忽略；`wm size 1800x720 -d 3` 会把整屏放大回 1920；右侧留空只是让位。

### App 内建的 adb 通道（LocalAdb）

普通应用改不了别的包的 appops（`AppOpsManager.setMode` 要系统签名，`Runtime.exec("appops …")`
出来的进程还是自己的 uid）。所以走这条路：

```
车机 adbd 常驻监听 0.0.0.0:5555（persist.adb.tcp.port=5555）
        ↓ App 在回环上做一次标准 adb 握手 → 得到 shell 权限
   appops set com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW deny
```

约 390 行，无第三方库：

- 自己实现 adb 帧（`CNXN / AUTH / OPEN / WRTE / OKAY / CLSE`，24 字节小端头 + CRC32）
- 应用内置固定 RSA-2048 密钥（PKCS#8 存于应用私有目录），重装 / 清数据 / 重启后还是同一把钥匙
- 签名兼容 `NONEwithRSA`（对原始 token 的 SHA-1 DigestInfo 做 PKCS#1 v1.5）、`SHA1withRSA`、`SHA256withRSA` 及字节序变体；连上后自动记住本机 adbd 认的那种

**1.17 起通道是一条长连接**：握手一次后所有命令都在同一通道上开子流，一个进程内最多弹一次
「允许 USB 调试吗」；只有通道真断了（adbd 重启、休眠醒来）才重新握手。
1.43 起主机首次点过「允许」后，App 会把内置公钥自动追加进 `/data/misc/adb/adb_keys` 并回读确认；
之后重启车机 adbd 直接认这把钥匙，开机自检 / 救屏 / 侧栏开关全程免弹窗。
第一页「2. 获取USB调试权限」按钮可一键重做（USB 永久授权 + 悬浮窗 + 无障碍）。

只走本机回环，不开端口、不连外网；密钥只存应用私有目录，`INTERNET` 权限只为建 socket。

## 为什么可行

实车 `dumpsys`：

| displayId | 身份 | 分辨率 | flags |
|---|---|---|---|
| 0 | 中控主屏 | 2560×1440 | ALLOWED_TO_BE_DEFAULT |
| 2 | 仪表屏 | 1920×720 | OWN_CONTENT_ONLY、**SECURE** |
| **3** | **副驾屏** | **1920×720** | OWN_CONTENT_ONLY、SECURE |
| 4 | HDMI 外接 | 1920×1080 | PRESENTATION |

关键在于 display 3 **不是 `FLAG_PRIVATE`**，`dumpsys car_service` 里三块物理屏都是 `is unrestricted`，
所以任何应用都能往上投放 Activity：

```
am start --user 10 --display 3 -n com.feiniu.music/com.feiniu.music.MainActivity   → 副屏出现飞牛音乐
```

机制因此很简单：**坞本身是一个 Activity，被 `setLaunchDisplayId(3)` 投到副屏；点图标时把目标应用
也投到同一个 displayId**。同屏投放，不涉及跨屏权限，也不用碰 `com.leapmotor.carservice`。

## 三种结果与对策

| 现象 | 含义 | 怎么办 |
|---|---|---|
| 副屏出现坞，点图标能打开 | 这台 ROM 完全放开 | 收工，第三页可随时重新投放 |
| 副屏出现坞，点图标没反应 | 允许上屏，但拦第三方拉起 | 用「备用：Presentation」显示坞，拉起应用改走 adb |
| 坞跑到主屏去了 | `setLaunchDisplayId` 被忽略 | 用「备用：Presentation」 |

```bash
adb shell am start --user 10 --display 3 -n <包名>/<Activity>              # 备用拉起
adb shell am start --user 10 --display 3 -n com.c11.dock/.DockActivity    # 直接投坞
```

## 开机自启动（1.63）

第一页「开机启动悬浮球」开关打开后，开机走多重保险把球挂上副屏：

1. **广播**：`BootReceiver` 监听 `BOOT_COMPLETED` / `QUICKBOOT_POWERON` / `USER_UNLOCKED` /
   `MY_PACKAGE_REPLACED`（覆盖安装后不用重启球也会回来）。有的 ROM 不给副用户发标准开机广播，
   `USER_UNLOCKED` 在解锁时补一发。
2. **跟随导航**：服务起来后不马上挂球，先用应用内 adb 通道每 2 秒查一次 `ps`，
   等车机自带导航 `com.leapmotor.autonavi` 进程出现（最多 5 分钟）再挂球——
   地图是开机后必拉起的进程，拿它当「系统就绪」的锚点，时序差异最大的车机也能跟上。
   adb 通道不可用时自动退回第 3 条。
3. **等屏重试**：开机瞬间副屏常常还没枚举出来，`resolveDisplay` 失败不再直接 `stopSelf`，
   改为每 2 秒重试，最多约 1 分钟；超时回退主屏挂球并 toast 提示。
4. **电池优化白名单**：授权按钮跑 `cmd deviceidle whitelist +com.c11.dock` 并用
   `PowerManager.isIgnoringBatteryOptimizations` 回读确认，防止 ROM 清后台冻结前台服务。
5. **START_STICKY + 前台服务**：进程被杀后系统自动重建。

「隐藏侧栏专用开机自检」保留原行为：悬浮球启动 1 秒后自动恢复副屏桌面（侧栏权限放回 allow +
拉桌面 + 唤醒键），恢复完 0.5 秒后重新隐藏侧栏。

注意：Android 规定用户在系统设置里「强行停止」应用后，应用收不到任何广播（包括开机广播），
直到用户再手动打开一次应用。这是系统行为，无法绕过。

## 已知限制

- 坞里没有窗口管理，一次只在副屏显示一个应用；点另一个会盖掉前一个。
- 目标应用若声明 `resizeableActivity=false` 且 targetSdk 老，可能被系统拽回主屏。
- 副屏 720p，2.0× 下 6 列、约 2.5 行可见；嫌挤就调 1.5×。
- 没做图标排序配置，固定「自己装的 → 车机预装 → 系统组件」，组内拼音排。
- **悬浮球面板不能输入文字**：overlay 必须 `FLAG_NOT_FOCUSABLE`，没有焦点就弹不出输入法。
  要打字（搜索之类）还是用 Activity 坞。
- 悬浮球挂在选中的那块屏，换屏需先关闭再开启。
- `←` / `⌂` 都依赖 adb（`⌂` 是 `am start --display`）；adb 不通时只 toast 原因，不会误退主屏。
- `⌂` 拉起 `com.leapmotor.copilotshowapp` 的 launcher activity 到副屏；不是这个包就改 `NavService.PASSENGER_PKG`。

## 重新构建

不需要 Gradle，一个脚本跑完 aapt2 → javac → d8 → zipalign → apksigner：

```bash
bash build.sh
```

版本号在脚本顶部改一处（`VER_CODE` / `VER_NAME`），产物是 `狍子多屏应用坞-<版本>.apk`
（上传 Release 时资产名要换成 ASCII，见「安装」一节的说明）。
依赖 JDK 11+ 与 build-tools 34 + platform 32（默认找 `../sdkbuild/android-14`、`android-12`，`SDK_DIR` 可覆盖）。

签名密钥**不在仓库里**（`.gitignore` 已排除 `*.keystore`），首次构建自动生成一把。用自己的：

```bash
C11_KEYSTORE=/path/to/my.keystore C11_KEYSTORE_PASS=****** bash build.sh
```

> 换密钥签出来的包**不能覆盖安装**，必须先 `adb uninstall com.c11.dock`。长期用就固定一把并备份。

## 源码结构

```
app/AndroidManifest.xml
app/res/drawable/ic_launcher.xml
app/res/drawable-nodpi/ball.png    内置悬浮球图标
app/res/values/strings.xml         应用名、通知渠道、无障碍说明
app/res/xml/nav_service.xml        无障碍配置：不读窗口内容
app/src/com/c11/dock/
    MainActivity.java     控制面板：选屏、投放、缩放、筛选、自启、侧栏、悬浮球、无障碍
    DockActivity.java     副屏上的坞本体
    DockView.java         坞界面：时间 + 图标网格（Activity / Presentation / 悬浮球面板共用）
    AppListLoader.java    读可启动应用列表
    DockLaunch.java       把应用投到指定 display
    FloatBallService.java 副屏常驻悬浮球：createDisplayContext + overlay + 半屏面板
    BallIcon.java         自定义图标：解码 / 存 PNG / 历史清理
    CircleCropView.java   圆形取景：拖动平移、双指或滑块缩放
    IconCropActivity.java 取景界面
    NavService.java       `←` 注入 BACK 到副屏、`⌂` 拉回副屏默认界面
    LocalAdb.java         127.0.0.1:5555 上的极简 adb 客户端（长连接复用）
    BootReceiver.java     开机投放 / 拉起悬浮球
    Displays.java         屏幕枚举与自动选屏
    Prefs.java / Ui.java  偏好与界面小工具
build.sh
```

## 版本记录

| 版本 | 内容 |
|---|---|
| 1.8 | 常驻悬浮球、`←` / `⌂` |
| 1.9 | 圆形图标、大小 / 透明度档位；修 `⌂` 变全黑 |
| 1.11 | 自定义图标（圆形取景 + 缩放 + 历史） |
| 1.12 | 面板毛玻璃 |
| 1.13 | 全屏 / 缩小、黑 / 白玻璃、首页分栏导航 |
| 1.14 | 悬浮窗 / 无障碍授权走本机 adb |
| 1.15 | 全屏键改图标；修切尺寸后图标消失、白玻璃下顶栏白字 |
| 1.16 | `←` 改为注入 BACK 到副屏，不再误退主屏应用 |
| 1.17 | adb 通道改长连接，授权弹窗降到一进程一次 |
| 1.18 | 中文名改「狍子多屏应用坞」，产物文件名带版本号，文档精简 |
| 1.19 | 修毛玻璃偶发失效：模糊 flag 不再受异步探测结果影响 |
| 1.20 | 玻璃蒙版 72%→66%、模糊半径 26dp，模糊看得见了；系统没开模糊可点一下用 adb 打开 |
| 1.21 | 加「透明度」进度条（0–90）实时调玻璃浓淡；玻璃色加「自动」跟系统深浅色 |
| 1.22 | `⌂` 改为把 HOME 键投到副屏（实测会把副屏投黑，1.23 撤销） |
| 1.23 | `⌂` 改为 adb `am start --display` 拉起 copilotshowapp，不再发 HOME |
| 1.24 | `⌂` 拉起桌面改多写法重试（包名 / user 0 / 组件名），并回读前台确认 |
| 1.25 | 加「拯救副屏桌面」按钮；悬浮球启动时自动检测空屏并拉回桌面 |
| 1.26 | `⌂` 的 `am start` 按 user 10 / 0 逐个试，成功后补一次唤醒+轻点让屏真正画出来 |
| 1.27 | 起之前先 `pm list packages --user` 确认装了，没装的 user 直接跳过 |
| 1.28 | 唤醒+轻点只绑定「拯救副屏桌面」和启动自检，`⌂` 不再补输入事件 |
| 1.29 | 拯救副屏时顺带把 copilotshowapp 的 `SYSTEM_ALERT_WINDOW` 放回 allow（恢复左侧侧栏），另加「恢复侧边栏」按钮 |
| 1.30 | 「启动自检副屏」做成开关，默认关闭（同日 1.31 整条删除） |
| 1.31 | 删掉启动时自动自检，只保留手动「拯救副屏桌面」 |
| 1.32–1.33 | 自检加回成开关（隐藏侧栏时弹窗询问）；1.34 整条回滚——自检会抢在开机 USB 授权前调 adb |
| 1.34 | 副屏桌面改成三按钮（拯救 / 拯救并恢复侧栏 / 开关侧栏）；面板新增「打开方式」小窗 / 全屏 |
| 1.35 | 删「拯救副屏桌面」（无效果），留「恢复副屏桌面」；侧栏拆成「隐藏侧栏 / 恢复侧栏」两按钮 + 大字提醒框，并从第一页挪到第二页；USB 调试自动尝试永久授权并新增加按钮 |
| 1.36 | 隐藏侧栏下方加回「隐藏侧栏专用开机自检」开关：启动 5 秒恢复副屏桌面，再过 3 秒重新隐藏侧栏；提醒框文案更新 |
| 1.37 | 分页重排为 4 页：第一页 = 悬浮球开关 + 授权相关（悬浮窗 / USB / 无障碍 / 副屏桌面）+ 缩放；第二页只留外观 / 图标 / 应用面板；第三页「旧版投屏功能」= 目标屏幕 / 投放 / 应用列表筛选；第四页「关于」= 版本号 + 赞赏码 |
| 1.38 | 实验：借已授权 adb 通道提权并试写 `adb_keys`（验证项，1.45 已删除） |
| 1.39–1.43 | 应用内置固定 RSA-2048 密钥；补齐该 ROM adbd 的签名校验方式，首次允许后把公钥写入 `adb_keys`，重启车机免弹窗 |
| 1.44 | 删除「开机自动投放」旧版投屏开关（开机只起悬浮球）；开机自检改为 1 秒后救屏、0.5 秒后隐藏侧栏 |
| 1.45 | 删掉「提权测试」；第一页悬浮窗 / USB 永久授权 / 无障碍合并为「2. 获取USB调试权限」一键获取悬浮球所需权限 |
| 1.46 | 第一页重新编号（3 副屏桌面、4 主界面缩放、5 副屏坞缩放） |
| 1.47 | 恢复副屏只发唤醒键，去掉点击动作 |
| 1.48 | 开机自检救屏延迟改为 1 秒 |
| 1.49–1.51 | 悬浮球面板重构、固定 ADB 密钥并入 assets（历史中间版本） |
| 1.52 | 杀进程改用 `am stack list` + `am force-stop`；悬浮球面板新增杀进程按钮；自定义应用首点直达选择器；USB 授权检测改为以通道探测为准 |
| 1.53 | 悬浮球杀进程图标由骷髅改为垃圾桶；系统应用改为确认后也能杀 |
| 1.54 | 按 `RootTask` 分块解析任务栈，优先取 `visible=true` 的任务；保存自定义清单不再关闭重投，改为就地刷新 |
| 1.55–1.59 | 实机联调：修复内置 adb 通道复用时的子流串台（按响应流 id 过滤） |
| 1.60 | 清理调试日志，实机验证悬浮球与主界面均可杀掉副屏应用 |
| 1.61 | 主页说明改为面向用户的使用步骤（不讲技术细节），并致谢工控人家的技术指导 |
| 1.62–1.63 | 主界面重排：删开机自检结果条，「投屏应用」升为第一页第 3 节（点开弹图标选择，单应用直投副屏）；方向盘控制（零跑广播 `com.leapmotor.steerwheelcontrol.media`，action 1/4/7）做进第一页，三档可选：关闭 / 全部接管（`dispatchMediaKeyEvent`）/ 仅副屏（display 3 顶层包名 == 音频焦点持有者才转发）；坞内长按拖动排序重写为手动触摸接管（ROM 框架 `startDragAndDrop` 在多用户副屏发不出 DragEvent），顺序三处共用；悬浮球大小 / 不透明度改进度条（40~128 / 8%~100%）；开机自启动五重保险：BOOT_COMPLETED 外加 QUICKBOOT_POWERON / USER_UNLOCKED / MY_PACKAGE_REPLACED，跟随车机自带导航 `com.leapmotor.autonavi` 进程起来再挂球（每 2 秒查一次 ps，最多 5 分钟），副屏未就绪重试约 1 分钟，授权时顺手 `cmd deviceidle whitelist` 加电池优化白名单，START_STICKY 兜底 |

## 来源

全部代码为自写，只用 Android 公开 API（`setLaunchDisplayId`、`Presentation`、`DisplayManager`、
`GridLayout`）。没有引用车厂私有接口，也没有使用第三方逆向得到的代码。
AOSP `Launcher3` 的 `SecondaryDisplayLauncher`（Apache-2.0）是同类的官方参考实现。

杀进程方案与解析思路参考了**工控人家（TriSplit）** 的实现，感谢工控人家对本项目的技术指导。

代码里的 `com.leapmotor.*` 只是**运行时识别本机窗口和权限用的字符串**（就像任务管理器列出进程名），
不包含、不复制、不调用任何车厂代码。

## 免责声明

- **个人自用**项目，与零跑 / Leapmotor 无隶属、授权或背书关系，车型名仅用于说明适用环境。
- 面向**你自己拥有的车机**。装第三方启动器、改系统设置、动 adb 都可能让车机异常
  （副屏界面错乱、自启失败、某应用行为改变），请自行评估并承担后果。
- **不提供绕过系统安全机制的方案**：adb 通道是标准握手，必须你在车机上手点「允许 USB 调试」才授权，
  公钥由 adbd 自己写进 `adb_keys`，是 Android 既定行为。它只执行 `appops` / `settings` 命令，
  不驻留、不提权、不联网。
- 不做任何密钥、账号、证书的窃取或复用；生成的 RSA 密钥只存在应用私有目录。
- 无障碍服务只做按键注入与拉回默认界面，配置 `canRetrieveWindowContent="false"`：
  不读屏幕内容、不听按键、不接管输入法。
- 悬浮球是普通 `TYPE_APPLICATION_OVERLAY` 前台服务，需要你自己授权「显示在其他应用上层」。
- 作者不对使用本项目产生的任何直接或间接损失负责。

## License

[MIT](LICENSE)。随便用、改、再发，保留版权声明即可。
