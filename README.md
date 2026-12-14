# 狍子异屏悬浮应用坞 · paozidocker

![Android 12](https://img.shields.io/badge/Android-12%20%2F%20SDK%2032-brightgreen)
![minSdk 26](https://img.shields.io/badge/minSdk-26-blue)
![no root](https://img.shields.io/badge/root-not%20required-success)
![license MIT](https://img.shields.io/badge/license-MIT-black)
[![release](https://img.shields.io/github/v/release/anro666/paozidocker?label=download%20apk)](https://github.com/anro666/paozidocker/releases/latest)

零跑车机的**副屏应用坞**：把一块应用图标网格投到副驾屏（display 3），点图标就在副屏上打开那个应用。
投放和启动应用全程 AOSP 公开 API，不需要 root、不需要电脑、不需要系统签名。
1.8 起还有第二种形态——**常驻悬浮球**（overlay 挂在副屏上，点开半屏面板），以及**返回 / 主页键**（补副屏没有导航栏的洞）。
1.9 把球换成圆形图标，并加了**大小 / 透明度**两行档位，同时修掉「`⌂` 按了变全黑」。
1.11 起图标可以**换成你自己的图片**（圆形取景 + 缩放，换过的留历史），1.12 起悬浮球面板支持**毛玻璃背景**。
1.13 面板多了**全屏 / 缩小**（全屏后仍是毛玻璃）、玻璃可染**黑 / 白**两色，1.14 把悬浮窗 / 无障碍授权也搬进了 App（车机屏蔽系统设置页时走本机 adb），主界面左侧一列按钮「应用坞投屏设置 / 悬浮球设置 / 请作者吃根棒棒糖」，点哪个只显示哪一栏，顶部直接标出开源地址。
1.15 把面板的全屏 / 缩小换成图标，并修掉「切一次尺寸应用全消失」和「白玻璃下顶栏按钮白字看不清」两个 bug；
1.16 修掉「面板的 `←` 退的是主屏应用」—— 全局 BACK 只认主屏，改用 `input -d <屏> keyevent 4` 注入到副屏；
1.17 把 adb 通道改成一条长连接复用，「允许 USB 调试吗」从「每次按返回都弹」压到「一个进程最多弹一次」。
（其中侧栏隐藏、`←` 返回、悬浮窗 / 无障碍授权走的是本机 adb 通道，App 会自己连车机的 adbd 拿 shell 身份，
见下方「不少功能依赖 USB 调试」和「App 内建的 adb 通道」。）

> **⚠️ 不少功能依赖 USB 调试**
>
> 这个 App 有几项能力是借**本机 adb 通道**（`127.0.0.1:5555`，连车机自己的 `adbd`）完成的。
> 前提是车机上**至少允许过一次 USB 调试**（建议勾上「始终允许使用这台计算机进行调试」），
> 否则下面这些点了没反应：
>
> | 功能 | 实际执行的命令 |
> |---|---|
> | 隐藏 / 恢复副屏右侧侧栏 | `appops set <侧栏包> SYSTEM_ALERT_WINDOW deny` / `allow` |
> | 悬浮球面板的 `←` 返回键 | `input -d 3 keyevent 4`（BACK 只投到副屏） |
> | 「adb 授权」悬浮窗 | `appops set com.c11.dock SYSTEM_ALERT_WINDOW allow` |
> | 「adb 开启」无障碍 | `settings put secure enabled_accessibility_services "…/NavService"` + `accessibility_enabled 1` |
>
> 尤其是**车机把「显示在其他应用上层」和「无障碍」两个系统设置页都拦掉**（点进去只提示
> 「您的车辆不支持此功能」）的情况：这两项只能靠 adb 打开，没有 adb 就没有悬浮球可点。
>
> 反过来说，走 AOSP 公开 API 的那部分——应用投放、悬浮球窗口本身、自定义图标、毛玻璃、
> 全屏 / 缩小——**不需要 adb**，没有 USB 调试也能正常用。

> **兼容性**
>
> - **经测试，副屏悬浮球在 C16 / C11 / D19 上均可使用。**
> - 应用坞投放走的是公开 API，这三款上同样可用；`←` 返回靠 adb 注入按键、`⌂` 靠无障碍拉默认界面。
> - **「隐藏侧栏」只在 24 款 C11（8295）上实测过**，其他车型没有验证过侧栏隐藏；
>   副屏本来就没有那条栏的话，这一节不用点。
> - 主测试环境是 24 款 C11（Android 12 / SDK 32），display 3 = 副驾屏 1920×720。

> An app dock for **Leapmotor** passenger displays (tested on C16 / C11 / D19). A grid of app icons is launched onto
> display 3 via `ActivityOptions.setLaunchDisplayId()`, and tapping an icon launches that app on the
> same display. Public Android APIs only — no root, no system signature, no vendor SDK, no decompiled
> third-party code. Also contains a ~390-line minimal **adb client** that talks to the car's own
> `adbd` over loopback to flip one `appops` flag (hiding the vendor sidebar overlay).

⚠️ 个人自用项目，跟零跑 / Leapmotor 无任何关联，未获其授权或背书。改车机设置、装第三方启动器有风险，
自行评估、自负后果。详见文末「免责声明」。

## 快速跳转

- [为什么可行](#为什么可行) · [安装](#安装) · [使用](#使用)
- [两种形态](#两种形态activity-坞-和-常驻悬浮球) · [返回 / 主页键](#返回--主页键)
- [副屏右侧那条侧栏](#副屏右侧那条侧栏24-款-c11-8295-实测其他车型未验证) · [App 内建的 adb 通道](#app-内建的-adb-通道localadb)
- [应用列表筛选](#应用列表筛选三档) · [开机自动投放](#开机自动投放)
- [已知限制](#已知限制) · [重新构建](#重新构建) · [免责声明](#免责声明) · [License](#license) · [打赏](#打赏)

## 为什么可行

实车 `dumpsys` 已经确认：

| displayId | 身份 | 分辨率 | flags |
|---|---|---|---|
| 0 | 中控主屏 | 2560×1440 | ALLOWED_TO_BE_DEFAULT |
| 2 | 仪表屏 | 1920×720 | OWN_CONTENT_ONLY、**SECURE** |
| **3** | **副驾屏** | **1920×720** | OWN_CONTENT_ONLY、SECURE |
| 4 | HDMI 外接 | 1920×1080 | PRESENTATION |

关键在于 display 3 **不是 `FLAG_PRIVATE`**，`dumpsys car_service` 里三块物理屏都是 `is unrestricted`，
所以任何应用都能往上投放 Activity。实车已验证：

```
am start --user 10 --display 3 -n com.feiniu.music/com.feiniu.music.MainActivity   → 副屏出现飞牛音乐
```

于是这个坞的机制就很简单：**坞本身是一个 Activity，被 `ActivityOptions.setLaunchDisplayId(3)` 投到副屏；
它点图标时把目标应用也投到同一个 displayId**。同屏投放，不涉及跨屏权限，也不用碰 `com.leapmotor.carservice`。

## 安装

自行下载 APK 装到车机上：到 [Releases](https://github.com/anro666/paozidocker/releases) 下载最新的
文件名带版本号（例如 `paozidocker-1.17.apk`），拷进车机（U 盘、车机文件管理器、手机传都行），点开安装即可。
同一个签名密钥签名，装新版会直接覆盖旧版，悬浮球设置和图标历史都保留。

装完**先去车机设置里允许一次 USB 调试**（打开「开发者选项 → USB 调试」，插上线后勾「始终允许使用这台计算机进行调试」）。
App 里有好几项功能要借这条 adb 通道，详见下方「不少功能依赖 USB 调试」；只投放、只用坞的话可以先跳过。

装完如果车机应用列表里看不到它：

```bash
adb shell pm install-existing --user 10 com.c11.dock
```

## 使用

1. 在主屏打开「狍子异屏悬浮应用坞」。
2. 列表里选中 `display 3`（默认会自动选中副驾屏）。
3. 点那条通栏的蓝色「投到所选屏」按钮。
4. 副屏出现坞 → 点任意图标，该应用就在副屏打开。

坞顶部有「筛选：xx」「刷新」「关闭」三个按钮，筛选可以在副屏上直接切，不用回主屏。
长按任意图标，底部会告诉这个应用装在 `/data`、`/product` 还是 `/system`。

副屏坞右上角的「关闭」会让副屏回到底下原来那个界面（跑跑桌面歌词等）。

### 两种形态：Activity 坞 和 常驻悬浮球

1.8 起多了第二种形态，在主界面右侧那栏「悬浮球相关」里开启：

| | Activity 坞（第 2 节投放） | 常驻悬浮球（第二栏） |
|---|---|---|
| 入口 | 投一次，占满副屏 | 副屏上一个圆形图标球，拖到顺手位置 |
| 生命周期 | 跟目标应用抢前台，切走就被盖住 | overlay 窗口，一直浮在应用上面 |
| 点开 | — | 半屏应用面板，点图标同屏启动 |
| **能否输入文字** | 能 | **不能**：overlay 抢不到焦点，弹不出输入法 |
| 适合 | 长时间当桌面用 | 临时切应用、当快捷入口 |

两者互不影响，可以同时开。悬浮球是前台服务（有常驻通知），开机时如果它是开着的会自动拉起。

球的样子**可以由你自己换**（1.11 起）：「图标」那行点「选择图片」，走的是系统文件管理
（`ACTION_OPEN_DOCUMENT`，不需要存储权限），选完先进入**圆形取景**——拖动图片移动位置、
拖滑块或双指缩放，圆里的内容就是球上最终看到的，四个角会被裁掉。点「用这张图」才落盘。

换过的图都留在 `files/ball_icons/` 里，界面下面那条圆形缩略带就是历史：点一下切回去、
长按删掉，最多留 12 张（超了自动删最老的）。「恢复默认」只清当前选择、并不删历史，
随时能点回来。没换过的时候用的是内置图标（`res/drawable-nodpi/ball.png`，256×256，
圆形遮罩 + 一圈细描边）。

紧挨着开关下面有两行档位（跟图标互不影响）：

| 档位 | 值 | 说明 |
|---|---|---|
| 大小 | 96 / 128 / 160 / 200 px | 直接按副屏像素算，不受坞的缩放系数影响 |
| 透明 | 100% / 85% / 70% / 50% | 走窗口的 `LayoutParams.alpha`，连描边一起变淡 |

点完立刻生效（服务收到 `ACTION_REFRESH` 就地 `updateViewLayout`），位置不丢、不用重开。
换图标也走同一条路：球就地换成新图，不用重启服务、位置不动。

悬浮球的位置记在 `Prefs` 里，拖动不会跳。如果这块屏不允许第三方悬浮窗，
会 toast 一句然后回退到主屏，不会整个挂掉。

### 面板的毛玻璃（1.12）

点开球弹出的那块面板，背景默认是**毛玻璃**：窗口加 `FLAG_BLUR_BEHIND` +
`setBlurBehindRadius(22dp)`，让系统把面板身后的应用模糊掉（Android 12 的跨窗口模糊）。

```java
lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
lp.setBlurBehindRadius(dp(22));
```

这条只在系统开了 `window_blur` 时有效。ROM 关掉了这个特性的话，flag 会被**静默忽略**——
不报错、不影响任何功能，看起来就是一块半透明纯色。所以主界面这一行会直接标出
「系统支持模糊 / 系统未开模糊」，也可以手动切成「纯色」（`0xB8` → `0xFF` 不透明）。

想通过 adb 确认 / 打开：

```bash
adb shell settings get global window_blur_enabled        # 1 = 开
adb shell settings put global window_blur_enabled 1      # 打开（部分 ROM 需要重启 SystemUI）
```

> 毛玻璃是**窗口 flag**，改完不能就地换，得重建窗口：App 里改这个设置后，已经开着的面板会
> 自动收起，再点球就是新样式。大小 / 透明度不受影响，仍然是就地 `updateViewLayout`。

### 全屏 / 缩小（1.13，1.15 改成图标）

面板标题栏「←」后面那个键：点一下面板铺满整块副屏，同一个键立刻变成「缩小」，点回去就是默认的半屏大小。
1.15 起不再写文字，换成两个矢量图标 —— 四角朝外 = 全屏（`ic_full`），四角朝内 = 缩小（`ic_shrink`），
颜色跟着面板前景色走（白玻璃时自动变深），无障碍里读作「全屏 / 缩小」。

实现上只是改 overlay 窗口的宽高再 `updateViewLayout`，**不动窗口 flags** —— 所以 `FLAG_BLUR_BEHIND` 一直在，
全屏之后面板仍然是毛玻璃，不会变成实心板。全屏时面板圆角和内边距归零，网格按新的可用宽度重算列数。

> 1.13 有个 bug：切一次全屏 / 缩小，应用图标就整块消失。原因是 `onSizeChanged` 里同步
> `grid.removeAllViews()` 再 `addView` —— 这时正处在 layout 过程中，`GridLayout` 内部的 children
> 计数会被打乱，结果一个子 View 都不画。1.15 改成统一 post 到布局结束后重建（`DockView.rebuildSoon()`），
> 窗口改完宽高还会再触发一次，列数就跟着新宽度走了。

### 黑玻璃 / 白玻璃（1.13）

「毛玻璃 / 纯色」下面多了「玻璃色：黑玻璃 / 白玻璃」。这不是把毛玻璃改成纯色 ——
换的只是盖在模糊层上的那层半透明蒙版颜色：

| | 蒙版颜色 |
|---|---|
| 黑玻璃 | `0xB80B0E12`（72% 黑） |
| 白玻璃 | `0xB8EFF3F8`（72% 白） |

窗口 flag 不变，身后的应用照样是模糊的，只是整体偏暗或偏亮。白玻璃下界面文字会自动换成深色
（`DockView` 里 `fg` / `dim` 跟着染色走），否则白底白字看不清 —— 1.15 顺手补了顶栏那排按钮
（筛选 / 刷新 / 关闭），之前它们用的是 `Ui.button` 固定的浅色字，白玻璃上是白底白字。

### 返回 / 主页键

副屏没有系统导航栏，点开一个应用之后用户没法返回——这是坞和悬浮球都有的洞。
1.8 在两者的标题栏加了 `←` 和 `⌂`。**1.16 起 `←` 改成走 adb，不再用无障碍**，原因如下。

#### `←`：全局 BACK 是错的那一半（1.16 修）

1.8~1.15 的写法是标准的全局动作：

```java
performGlobalAction(GLOBAL_ACTION_BACK);   // ←（1.15 及以前）
```

看着没问题，实际是错屏：它底层走 `sendDownUpKeyEvents()`，**只往 display 0 注入 BACK 键**。
车机上前台焦点一直在中控主屏，于是按 `←` 退掉的是**主屏那个应用**，副驾屏上的应用一动不动 ——
不是偶发 bug，是这套 API 压根不认屏。同理 `GLOBAL_ACTION_HOME` 也只认主屏（见下面的 `⌂`）。

能指定屏幕的只有 shell 的 `input` 命令，后端 `InputManager` 会把键事件注入到那块屏的焦点窗口：

```bash
input -d 3 keyevent 4          # KEYCODE_BACK，只作用于 display 3
```

本项目本来就有本机 adb 通道（`127.0.0.1:5555`，隐藏侧栏用的是同一条），shell 身份自带 `INJECT_EVENTS`，
直接复用即可，不用装任何额外东西。1.16 的实现：

1. 先 `dumpsys window displays` 读一下那块屏的 `mCurrentFocus`；
2. 如果前台就是 `com.leapmotor.copilotshowapp`（副驾屏自己的初始界面），**什么都不做**，
   否则一退就把那块屏退成黑的 —— 这时面板会顺手收起来，等于「返回 = 关面板」；
3. 否则 `input -d <屏号> keyevent 4`，按下的是副屏上那个应用自己的返回。

失败（通常是车机没允许过 USB 调试）时不退任何界面，只在面板上 toast 出命令和原因 ——
宁可什么都不做，也不要把主屏的应用退掉。

#### `⌂`：不能发系统 HOME（1.9 修）

无障碍的 `GLOBAL_ACTION_HOME` **只作用在主屏**，而副驾屏根本没有系统桌面，
按下去的后果是把我们盖住的那个界面收走、露出一块全黑。所以 `⌂` 做的是「把这块屏自己的默认界面拉回来」：

```java
pm.getLaunchIntentForPackage("com.leapmotor.copilotshowapp")   // 副驾屏界面的宿主（侧栏也是它）
  → ActivityOptions.setLaunchDisplayId(3)                       // 在那块屏上重新拉起
  → 失败再退一步：ACTION_MAIN + CATEGORY_HOME 也带上 launchDisplayId
```

`com.leapmotor.copilotshowapp` 就是副驾屏那条侧栏的宿主、也是那块屏默认画面的应用，
所以重新拉起它等于「回主页」。如果哪天它换了包名，`NavService.PASSENGER_PKG` 改一处即可。

无障碍服务的配置是 `canRetrieveWindowContent="false"`、只订阅 `typeWindowStateChanged`：
不读窗口内容、不听按键、不碰输入法。1.16 起它**只服务于 `⌂` 的最后兜底**（主屏场景和 HOME intent），
`←` 不再依赖它；要手动开一次（主界面第一栏第 8 节「去开启无障碍」）。

### 那个「允许 USB 调试吗」弹窗（1.17）

1.16 起「返回」要走 adb 注入按键，于是每次按返回都会重新连一次 adbd —— 而 adbd 的授权弹窗是
**按传输通道**弹的，结果就是「勾了始终允许，按一下返回还是弹一次」。

1.17 把 adb 通道改成**一条长连接复用**（`LocalAdb.Session`）：握手一次之后所有命令都在这条通道上
开子流（`OPEN` / `WRTE` / `CLSE`），一个 App 进程生命周期内最多只弹一次授权；
只有通道真的断了（adbd 重启、车机休眠醒来）才会重新握手。

顺带还做了一次抢救：授权成功后读 `/data/misc/adb/adb_keys` 看公钥在不在，
不在就尝试用 shell 身份把它追加进去（有些 ROM 这个文件对 shell 组可写，能写就永不再弹）。
结果会直接显示在「adb 授权」的状态栏里 —— 三种情况分别是：

| 状态栏提示 | 含义 |
|---|---|
| 公钥已写进 adb_keys | 这台车正常，以后不再弹 |
| 顺手把公钥写进了 adb_keys | 「始终允许」没生效，但我们自己写进去了，也不再弹 |
| 没把公钥存进 adb_keys | 只能靠长连接把弹窗压到「一个进程一次」 |

### 缩放

车机 dpi 偏低，1x 时字和图标太小，默认 **2.0×**（等效把 DPI 拉高一倍）。
主界面和副屏坞是**两套独立缩放**：

- 「3. 主界面缩放」：只影响控制面板自己（改完立即重建界面）
- 「4. 副屏坞缩放」：只影响副屏上的坞（改完自动关掉再重新投放）

各有 1.5× / 2.0× / 2.5× / 3.0× 四档。缩放也影响网格列数（放大 → 列数减少）。

### 悬浮窗 / 无障碍授权：系统页被屏蔽时走 adb（1.14）

有的车机把 `ACTION_MANAGE_OVERLAY_PERMISSION`（显示在其他应用上层）和
`ACTION_ACCESSIBILITY_SETTINGS`（无障碍）这两个系统页都拦掉了，点「系统页」只弹一句
「您的车辆不支持此功能」。1.14 起这两项都能在 App 里直接走本机 adb 完成，按钮就在对应那一行：

| 项目 | adb 命令 | 判定成功的依据 |
|---|---|---|
| 悬浮窗 | `appops set <包> SYSTEM_ALERT_WINDOW allow` | `Settings.canDrawOverlays()` 变 true，状态标「已授权」 |
| 无障碍 | `settings put secure enabled_accessibility_services "<包>/<包>.NavService"` + `settings put secure accessibility_enabled 1` | `NavService.enabled()` 变 true，状态标「已开启」 |

这两样都是**按用户存**的：appops 和 secure settings 各 user 一份，而这套 UI 跑在副驾那个 user 上。
所以 App 会依次试「当前用户 → `--user 10` → `--user 0`」，哪一次让状态真的变过来就算成功，
失败时把 adbd 的原始输出打出来，方便拿同一条命令去电脑上复核。

授权本身没被绕过：动的还是系统那两个开关，只是不再依赖那个被 ROM 藏起来的设置页。
前提仍是要先在车机上允许一次 USB 调试（勾「始终允许」），通道走 127.0.0.1:5555 回环。

## 副屏右侧那条侧栏（24 款 C11 8295 实测；其他车型未验证）

它不是系统栏，而是副驾屏应用 `com.leapmotor.copilotshowapp` 叠的一个普通悬浮窗：

```
Window #36 Window{f338e41 NavBarWindow}: mDisplayId=3
  package=com.leapmotor.copilotshowapp   appop=SYSTEM_ALERT_WINDOW
  mAttrs={(0,0)(160xfill) gr=END ... ty=APPLICATION_OVERLAY}
```

`ty=APPLICATION_OVERLAY` + `appop=SYSTEM_ALERT_WINDOW` 说明它就是靠「悬浮窗」权限弹出来的，
所以撤掉这个 appop 就整条消失，实测有效，而且不影响那个应用自己的界面（它还有个 Activity 在跑）：

```bash
adb shell appops set com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW deny    # 关掉，立即生效
adb shell appops set com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW allow   # 恢复
```

appops 设置重启后保留。到这里坞和它启动的应用都能用满整块 1920×720。

> ⚠️ 这一节只在 **24 款 C11（8295 / Android 12）** 上实测过。其他车型（C16 / D19）没有验证过
> 侧栏隐藏：有的车型副屏根本没有那条栏，有的栏可能换成了别的包名 —— 那就把
> `appops set <那个包> SYSTEM_ALERT_WINDOW deny` 里的包名换掉再试，或者干脆不点这一节，
> 投放和悬浮球本身不受影响。

**1.7 起这两条不用再敲了**：主界面第 7 节就是「隐藏侧栏 / 恢复侧栏」两个按钮，
旁边还实时显示当前状态（读的是 `AppOpsManager.unsafeCheckOpNoThrow`，不连 adb 也能看）。

原理见下面「App 内建的 adb 通道」。

> 走过的弯路（1.6 已从代码里删干净，不必再试）：`Settings.Global.policy_control` 沉浸策略对它无效
> （那只管 SystemUI 的栏）；`setLaunchBounds` + `setLaunchWindowingMode(FREEFORM)` 被 ROM 忽略；
> `wm size 1800x720 -d 3` 会把整屏放大回 1920，栏照样盖上来；给坞「右侧留空」只是让位。

### App 内建的 adb 通道（LocalAdb）

普通应用改不了别的包的 appops——`AppOpsManager.setMode` 要 `MANAGE_APP_OPS_MODES`（系统签名），
`Runtime.exec("appops …")` 出来的进程还是自己的 uid，一样没权限。所以 App 走的是另一条路：

```
车机 adbd 常驻监听 0.0.0.0:5555（persist.adb.tcp.port=5555）
        ↓ App 在本地回环上做一次标准 adb 握手
        ↓ 得到的 shell 权限 = adb shell 的权限
   appops set com.leapmotor.copilotshowapp SYSTEM_ALERT_WINDOW deny
```

实现只有 380 行（`LocalAdb.java`），不依赖第三方库：

- 自己实现的 adb 帧（`CNXN / AUTH / OPEN / WRTE / OKAY / CLSE`，24 字节小端头 + CRC32）
- RSA-2048 密钥首次生成后存在应用私有 `SharedPreferences`，`pkcs8` + `x509` 两段
- 签名同时支持 `SHA256withRSA` / `SHA1withRSA` 与大端/反转两种字节序，一共 4 种组合：
  已知有效的直接复用，未知的挨个试，全不通过就递公钥。有效的组合记下来，下次一握手就过。

**第一次点会弹窗**：车机主屏弹「允许 USB 调试吗」，勾上「始终允许」再点确定。
adbd 会把公钥写进 `/data/misc/adb/adb_keys`，以后 App 自己就能进，不再问。
没勾「始终允许」的话每次都会弹。

只用在本机回环（不开端口、不连外网），密钥只存应用私有目录；`INTERNET` 权限只是为了能建 socket。

若某台车的 adbd 只认固定密钥（公钥递了 3 次仍被拒），界面会直接把兜底的 adb 命令打出来。


### 应用列表筛选（三档）

车机的分区和「系统应用」不是一回事，而且**这台车的 QQ音乐、哔哩哔哩也塞在 `/system` 里**——
所以只看分区会误杀，得再叠一层包名判断：

| 路径 | 里面是什么 |
|---|---|
| `/data/app` | 你自己装的 |
| `/product/app`、`/oem/app` | 车机预装、面向用户的应用 |
| `/system/app`、`/system_ext`、`/vendor`、`/odm`、`/apex` | ROM 组件 **和** 被塞进来的第三方预装应用，混在一起 |

三档：

- **仅第三方**：只列 `/data/app`
- **含自带**（默认）：在 ROM 分区里，只排除包名像厂商/Android 自身组件的
  （`com.android.*`、`com.leapmotor.*`、`com.qualcomm.*`、`com.ecarx.*` 等），
  **QQ音乐（com.tencent.qqmusic）、哔哩哔哩这类会正常显示**——1.4 起改的就是这一条
- **全部**：连系统组件也一起列出来

排序也改了：**先「自己装的」→ 再「车机预装」→ 最后「系统组件」**，组内按拼音。
所以切到「全部」时，系统组件整齐排在后面，不会夹在常用应用中间。
车机自带的图标右上角有淡色「自带」角标、标签颜色偏灰；长按任意图标，底栏会写出它装在哪个分区。
底部计数：`N 个应用（M 个车机自带）· 已隐藏 K 个`。

## 三种结果与对策

| 现象 | 含义 | 怎么办 |
|---|---|---|
| 副屏出现坞，点图标也能打开 | 这台 ROM 完全放开 | 收工，可以开「开机自动投放」 |
| 副屏出现坞，点图标没反应/抛异常 | 坞能上屏，但拦第三方拉起别的应用 | 用「备用：Presentation」显示坞；拉起应用改用 adb（见下） |
| 坞跑到主屏去了 | `setLaunchDisplayId` 被忽略 | 用「备用：Presentation」 |

备用 adb 命令（坞里也会把失败那条打印出来）：

```bash
adb shell am start --user 10 --display 3 -n <包名>/<Activity>
```

直接投坞本身：

```bash
adb shell am start --user 10 --display 3 -n com.c11.dock/.DockActivity
```

## 开机自动投放

主屏界面里开启后，`BootReceiver` 会在开机时尝试把坞投到副屏。
Android 12 会拦后台启动 Activity，所以需要给它「显示在其他应用上层」权限（界面里有「去授权」按钮）。
开机自启失败不影响手动投放。

## 已知限制

- 坞里没有窗口管理，一次只在副屏显示一个应用；点另一个图标会盖掉前一个。
- 目标应用如果自己声明 `resizeableActivity=false` 且 targetSdk 老，可能被系统拽回主屏。
- 副屏 720p，2.0× 缩放下 6 列、约 2.5 行可见，应用多要滚；觉得挤就调 1.5×。
- 没做图标排序规则配置，固定按「自己装的 → 车机预装 → 系统组件」分组、组内中文拼音排。
- **悬浮球面板不能输入文字**：overlay 窗口为了不顶掉下面的应用必须 `FLAG_NOT_FOCUSABLE`，
  没有焦点就弹不出输入法。要打字（比如搜索）还是用 Activity 坞。
- 悬浮球挂在「第 1 节选中的那块屏」，换屏要先「关闭」再「开启」。
- 「返回」依赖无障碍服务；个别车机 ROM 会禁止第三方无障碍，那就只能靠应用自带的返回键。
- 「主页」是靠重新拉起 `com.leapmotor.copilotshowapp` 实现的（副驾屏没有系统桌面）。
  如果那台车的副驾默认画面不是这个包，把 `NavService.PASSENGER_PKG` 改掉再编一次即可。
  球大小 64–280 px、不透明度 20–100%，档位之外的精细值要改 `Prefs` 的默认值。

## 重新构建

不需要 Gradle，一个 shell 脚本跑完 aapt2 → javac → d8 → zipalign → apksigner：

```bash
bash build.sh
```

依赖：JDK 11+，以及 build-tools 34 + platform 32（默认去找 `../sdkbuild/android-14`、`../sdkbuild/android-12`，
可以用 `SDK_DIR` 覆盖）。

签名密钥**不在仓库里**（`.gitignore` 已排除 `*.keystore`）。首次构建会在仓库根自动生成一把自用密钥；
想用自己已有的：

```bash
C11_KEYSTORE=/path/to/my.keystore C11_KEYSTORE_PASS=****** bash build.sh
```

> 注意：Android 用签名识别「是不是同一个应用」。换了密钥签出来的包，**不能覆盖安装**在旧包上，
> 必须先卸载（`adb uninstall com.c11.dock`）。自己长期用就固定一把密钥并备份。

## 源码结构

```
app/AndroidManifest.xml
app/res/drawable/ic_launcher.xml
app/res/drawable-nodpi/ball.png  悬浮球图标（用户提供的像素头像，按脸部居中裁 108²，圆到 256px，~19KB）
app/res/values/strings.xml        通知渠道名、无障碍服务说明
app/res/xml/nav_service.xml       无障碍配置：不读窗口内容
app/src/com/c11/dock/
    MainActivity.java     主屏控制面板：选屏、投放、缩放、筛选、开机自启、侧栏开关、悬浮球、无障碍
    DockActivity.java     副屏上的坞本体（被 launchDisplayId 投过去）
    DockView.java         坞的界面：时间 + 图标网格（Activity / Presentation / 悬浮球面板 三处共用）
    AppListLoader.java    读可启动应用列表
    DockLaunch.java       把应用投到指定 display
    FloatBallService.java 副屏常驻悬浮球：createDisplayContext + overlay 窗口 + 半屏面板
    BallIcon.java         自定义图标：解码 / 存 PNG / 历史列表与清理（files/ball_icons/）
    CircleCropView.java   圆形取景控件：拖动平移、双指或滑块缩放、按圆渲染出正方形
    IconCropActivity.java 取景界面：确认后存图并设为当前
    NavService.java       「返回」发全局动作；「主页」改成拉回副驾屏自己的默认界面
    LocalAdb.java         本机 127.0.0.1:5555 上的极简 adb 客户端（跑 shell 命令）
    BootReceiver.java     开机自动投放 / 拉起悬浮球
    Displays.java         屏幕枚举与自动选屏
    Prefs.java / Ui.java  偏好与界面小工具
    AppEntry.java
build.sh
```

## 来源

全部代码为自写，只使用 Android 公开 API（`ActivityOptions.setLaunchDisplayId`、`Presentation`、
`DisplayManager`、`GridLayout`）。没有引用任何车厂私有接口，也没有使用第三方逆向得到的代码。
AOSP `packages/apps/Launcher3` 的 `SecondaryDisplayLauncher`（Apache-2.0）是同类的官方参考实现。

代码里出现的 `com.leapmotor.*` 包名只是**运行时识别本机窗口和权限用的字符串**，纯粹为了互操作
（就像任务管理器列出进程名），不包含、不复制、不调用任何车厂的代码或私有接口。

## 打赏

觉得作者做得好、这个坞确实省事，可以请我吃根棒棒糖。金额随缘就行 —— 不打赏也照样能用，功能一个不少。

| 支付宝 | 微信 |
|---|---|
| ![支付宝收款码](docs/pay_alipay.png) | ![微信收款码](docs/pay_wechat.png) |

App 里也有同一个入口：主界面左侧第三个按钮**「请作者吃根棒棒糖」**，点进去就是支付宝 / 微信两张码
（232×316dp 直接摆在页面上，不弹窗、不做点击放大）。
另外 App 顶部写着一行「本项目完全开源：https://github.com/anro666/paozidocker 欢迎各位提建议」，点它直接开浏览器
（车机没装浏览器时会自动把地址复制到剪贴板）。

## 免责声明

- 这是个**个人自用**项目，与零跑 / Leapmotor 无任何隶属、授权或背书关系。文中出现的车型名仅用于说明适用环境。
- 面向的是**你自己拥有的车机**。装第三方启动器、改系统设置、动 adb 都有导致车机异常的可能，
  包括但不限于：副驾屏界面错乱、开机自启失败、某车机应用行为改变。请自行评估并承担后果。
- **不提供任何绕过系统安全机制的方案**。「App 内建的 adb 通道」走的是标准 adb 握手，
  必须由你在车机上**亲手点「允许 USB 调试」**才会授权；公钥由 adbd 自己写进 `adb_keys`，
  是 Android 的既定行为，不是漏洞利用。它只执行一条 `appops` 命令，不驻留、不提权、不联网。
- 不做任何密钥、账号、证书的窃取或复用；App 生成的 RSA 密钥只存在它自己的私有目录里。
- 「返回 / 主页键」用到的无障碍服务**只调用 `performGlobalAction` 发两个全局动作**，
  配置里 `canRetrieveWindowContent="false"`、只订阅 `typeWindowStateChanged`：
  不读取屏幕内容、不监听按键、不接管输入法。不需要时随手在设置里关掉即可。
- 悬浮球是普通的 `TYPE_APPLICATION_OVERLAY` 前台服务，需要你自己授权「显示在其他应用上层」。
- 作者不对因使用本项目产生的任何直接或间接损失负责。

## License

[MIT](LICENSE)。随便用、改、再发，保留版权声明即可。
