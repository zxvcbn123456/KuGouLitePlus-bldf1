# 更新日志

本文件记录对外发布版本的变更。

---

## v1.4.0 · 自适应适配层 AutoAdapt（资源 id 按语义名跨版本解析，2027-01-01）

宿主 5.3.4 → 5.3.5 把底栏整棵资源树换名（`fx4/fm2/fm1/fm3/atl/fly` → `fx9/fm7/fm6/fm8/ath/fm3`），
旧 id 在 5.3.5 表里还指向**别的控件**（不是 0）⇒ 模块里写死的混淆 id 一升级就静默误伤。
这次加一层「语义解析」，以后换版本不用逐条改 id。

- 新增 `AutoAdapt.kt`（Kotlin）：
  - `init(classLoader)`：反射宿主 R 类（`nl.i` 11710 条 + `com.kugou.common.R$id`）建「语义名 → 当前版本 id」表
    （只收模块真正用到的 65 个语义名）；固定类名一个都解析不到时，扫宿主 `classes*.dex` 的 field_ids 按字段名反查 R 类名再反射
  - `idOf(res, pkg, legacyName)`：**5.3.4 混淆名 → 语义名 → 当前版本 id**；解析不到才退回 `getIdentifier(legacyName)`
  - `nameOf(res, id)`：**当前版本 id → 语义名 → 5.3.4 归一化名**；模块里所有 `resourceName(v) == "dl4"` 这类比较
    比的是同一套 5.3.4 命名空间 ⇒ 5.3.5 起照旧命中
  - 启动日志（`ModuleLog` → `/data/data/com.kugou.android.lagou.../files/kugou_vip_module.log`）：
    `autoadapt: 语义 id 表=N 项` / `自检 14/14 全部通过` / `全部语义 id 命中（无 fallback）` / `未命中(走 fallback) |…|`
- 接入点：
  - `MainHook`：`onPackageLoaded` 最先调 `AutoAdapt.init(classLoader)`；`Application.onCreate` 里调 `reportMisses()`
  - `UiCleaner.resourceName` → `AutoAdapt.nameOf`（全部 `resourceName(v) == "xxx"` 比较与 `idRuleMap` 查表自动跨版本）
  - `UiCleaner.ensureRuleIdInts` / `barTabsPresent` / 播放页 `dt7+elq` 判据 / 书签挂载 hook → `AutoAdapt.idOf`
  - `FloatingTabBar.idOf` / `resourceName`、`FloatingTabBarV2` 的 `getIdentifier` → 同上
- 顺手修两处 5.3.4 遗留错 id（白屏自恢复 `autoRecoverBlankDiscover`）：
  发现 tab 文字 `at0` → `ato`（5.3.4 的 at0 是顶栏反馈按钮）；底栏 tab 容器 `asx` → `atl`（asx 在 5.3.4 已不存在）
- `ajd` 修正：原 `STACK_ID="ajd"` 注释称 FragmentStackView，但 5.3.4 的 `nl.i` 里 ajd 语义是 `comm_apply_friend_layout`；
  FragmentStackView 的语义是 `comm_framework_pager`（5.3.4 = ak2 = 0x7f0a06eb）⇒ AutoAdapt 表里按语义改正
- versionCode 25 / versionName 1.4.0

---

## v1.3.16 · 词幕注册加「连上才算数」条件（2026-12-27）

用户：那你就添加这个条件进模块。

- `ensureRegistered()` 挂 `ConnectionListener`：`onConnected` 才置 connected=true；
  `onConnectTimeout`（4s）→ 记日志「词幕未安装 / 未启用 / 未在 LSPosed 勾系统界面作用域（装好后自动重试）」；
- 已注册但 15s 仍未连上 ⇒ 这次注册作废（unregister + destroy），下次播放回调/reconcile 自动重建再试
  —— 效果：没装词幕时不留一个空注册；装好词幕后自动接上，不用重启酷狗；
- `onAppCreate` 记一行 `词幕客户端检测`（试 `io.github.proify.lyricon` 与 fork `io.github.kifranei.lyricon.fork`；
  Android 11+ 包可见性可能挡住，仅作提示不作开关）；
- 注销时清 connected / lastRegisterAt。

---

## v1.3.15 · 「提供词幕歌词」5.3.4 适配 + 自诊断（2026-12-27）

用户：提供歌词词幕这个也修复一下。

5.3.4 的播放会话走 `android.support.v4.media.session.MediaSessionCompat`（classes13 `player/e.smali`
与 classes10 `service/MusicService.smali` 都在调它）——原实现只 hook framework
`android.media.session.MediaSession.setMetadata/setPlaybackState`，这条链依赖 support 库的
内部转发；这次做成**双通道**：

- 新增 hook `MediaSessionCompat.setMetadata(MediaMetadataCompat)`（从 getDescription/getString/getLong
  取 title/artist/album/id/duration）与 `setPlaybackState(PlaybackStateCompat)`（转成 framework
  PlaybackState 交给词幕）——support 与 androidx 两套包名都试；任一失败不影响另一路
- `LyricStore` 重写：候选目录从 1 个扩到 8 个（external/kugou/lyrics、kugou、kugou/lyric、lyrics、
  files/kugou/lyrics、files/lyrics、/sdcard/kugou/lyrics、/sdcard/kugou）+ 对 app 外部目录与
  filesDir 限深 3 递归扫（5.3.4 的 `GlobalEnv.a()` 会被 Sword 壳代理改写路径，兜住换路径）
- 匹配策略：`歌手 - 歌名` 前缀 → 去括号前缀 → hasty → 编辑距离 fuzzy → 文件名含歌名
- 诊断日志：`/storage/emulated/0/Download/KuGouLyric.log`（安装 / 换歌 / 找到的文件 / 投递结果 /
  失败原因全落盘；紧贴原 ModuleLog 同步写）

---

## v1.3.14 · 修胶囊盖住底栏（Z 顺序：fm2 的 elevation 把 atl/fly 压到下面）（2026-12-27）

用户：看到挡住底部了，看不清原来的了。

根因：5.3.4 的 fx4 是 ViewGroup，子视图**按 Z（elevation）排序绘制**。给胶囊底板
`fm2` 设了 `elevation = 6dp` 后，它被排到 `atl`(tab 区) / `fly`(播放球) 之后 ⇒
玻璃 + 实色兜底整个盖住 tab 图标和播放球。

修：`applyTo534` 给 `atl` 和 `fly` 也抬到 `6dp + 1`（它们没有背景，elevation 只影响
绘制顺序、不画阴影）；`Snapshot.raised` 记录原值，`restore()` 还原。

---

## v1.3.13 · 5.3.4 液态玻璃胶囊画出来（2026-12-27）

用户：玻璃胶囊画出来。

根因：5.3.4 的底栏结构换了（根是 ConstraintLayout `fx4`）——

```
fx4 ConstraintLayout
 ├ fm2 FrameLayout 90dp（marginTop 10dp）        ← 胶囊底板（fm1 → fm3 实心底）
 ├ atl FrameLayout（0dp×0dp，约束到 fm2）        ← tab 区（= locate 的 bar）
 └ fly RelativeLayout 52dp                      ← 播放球
```

`FloatingTabBar.applyTo` 开头 `if (lp !is FrameLayout.LayoutParams) return`：5.3.4 的
bar(atl) 的 lp 是 `ConstraintLayout.LayoutParams` ⇒ 整个改造直接 return，胶囊/玻璃都没画。

新增 `applyTo534()`（`FloatingTabBar.kt`）：

- 胶囊几何：`fm2` 左右内缩 16dp（`atl` / `fly` 都约束到 fm2，自动跟随）
- 胶囊轮廓：outline 画 62dp 半高圆角（顶对齐），阴影挂 fm2（elevation 6dp）
- 清底：`fm1`（HnVisualEffectLayout）+ `fm3`（实心 View）置 INVISIBLE；`atl/atm/atp/fx4` background 清空
- 玻璃：`LiquidGlass` 挂进 `fm2`（MATCH_PARENT × 62dp，cornerRadius 31dp），录 `MainContainerLayout`
- 显隐目标换成底栏根 `fx4`（藏 atl 只藏 tab，胶囊还在）
- 玻璃关/找不到内容根时挂圆角实色兜底（GradientDrawable 半高圆角）
- restore 还原 fm2 的边距 / 轮廓 / 阴影

---

## v1.3.12 · 去「免」字入口改走源头（ListenFreeEntry），不留容器（2026-12-23）

用户：发现页「免」字没了但外面的容器（白圆底）还在。
原因：UiCleaner 只把 `dl4`（MainTopImageView，「免」字图）GONE，容器是另一个 view。

新增 `FreeEntryBlocker.kt`（照 KuGouLiteModule NoFreeEntry 的 5.3.4 坐标）—— 四个入口开关恒 false，
入口整块不创建，图标+容器一起没有：

| 类 | 方法 |
|---|---|
| `com.kugou.android.app.home.discovery.ListenFreeEntry` | `q()` static 桥 |
| `ListenFreeEntry$Companion` | `canShowEntry()` / `canShowEntry(boolean)` |
| `ListenFreeEntryV5HomePage$Companion` | `canShowEntry()` |

- 沿用开关 `ui_free_listen_entry`（「免费听入口」，默认开）；MainHook 注册 `freeentry`。

---

## v1.3.11 · 修「第二次打开发现页全空白」：promo 翻页 hook 恢复 cur 分流（2026-12-23）

用户复现：装上 v1.3.9 / v1.3.10 后，第二次启动发现页整页空白（19:29:02 与 19:52:21 两张截图），
**把面板开关全部关掉也复现** ⇒ 不是任何带开关的净化规则。

对照三份日志（v1.3.6 正常 / v1.3.9 / v1.3.10）定位到唯一「不带开关、只随版本变」的改动：

| 日志 | 时刻 | 记录 |
|---|---|---|
| 19:52:17 第 2 次启动 | 17.800 | `UI净化[推广页] 翻页 target=1 cur=0` → `拦截翻页 … pinned=0` |
| 19:51:49 第 1 次启动（正常） | — | 没有这条翻页拦截 |

→ 5.3.4 启动时应用自己也会调一次 `SwipeViewPage.setCurrentItem(1)`（cur=0 → target=1）。
v1.3.6 旧逻辑 `pinned = if (cur == 2) 0 else 2` → 启动这次钉 2（钳回 1，正常）；
v1.3.7 为修「赚钱左滑」改成恒定 `pinned = 0` → 启动这次被钉到页 0，发现页空白。

改法：`pinned = if (cur == 1) 0 else 2` —— 只有已经停在页 1（赚钱）时的翻页才钉回 0
（赚钱左滑拦截保留），cur=0 的启动调用恢复旧行为 2。

---

## v1.3.10 · 去「领取会员」H5 弹窗（2026-12-23）

用户反馈：v1.3.9 装上后第二次启动「发现页全空白」+ 居中 toast「网络不佳，请稍候...」。
日志（19:28:57 那次启动）实锤不是发现页本身：

```
19:28:59.113 检测到活动WebView: https://activity.kugou.com/getvips/v-4163b2d0/dialogCheck.html?source_id=90132
19:28:59.122 检测到活动Activity: ...feeintercept.FeeInterceptWebActivity
19:28:59.126 DIAG addView: ... | 正在加载...|无法连接网络|点击重试|
19:28:59.145 页面切换 SupportRequestManagerFragment -> FeeInterceptWebFragment   ← 整页空白
19:29:01/03/05 已注入自动点击JS（AutoClicker 对 getvips 页反复点「领取」）
19:29:02/06 页面来回开关 4 次，之后才回 discovery
```

⇒ 空白是「领取VIP」H5 弹窗（FeeInterceptWebActivity / FeeInterceptWebFragment）自动弹出来、WebView 加载失败
+ 底栏仍高亮「发现」造成的。

新增 `VipWebPopupBlocker.kt`（照 KuGouLiteModule 5.3.21 的「去领取会员Web弹窗」做法）：
hook `FeeInterceptWebActivity.onCreate(Bundle)` → proceed 之后 `finish()`（super 后 finish，生命周期完整）。

- 新开关 `去领取会员Web弹窗`（`ui_vip_web_popup`，默认开）；MainHook 注册 `vipweb`（`debug_skip_vipweb` 可跳过）。
- 关掉开关恢复原行为（手动点「设为铃声」这类付费拦截页会正常弹出）。

---

## v1.3.9 · 去发现页下拉「二楼」容器（2026-12-23）

bldf1 原来只有「频道手势拦截」（floor.b.i 拦频道 fragment），没有 5.3.4 behaviors 包的两个 hook
⇒ 下拉还是把「二楼」容器拉出来：一张空白页 + 底部「回到首页」条。
按 KuGouLiteModule 的 NoSecondFloor（5.3.4 已验证）移植 `NoSecondFloor.kt`：

| Hook | 作用 |
|---|---|
| `PullStatusBehavior.onDependentViewChanged(…,3)` after | 状态字段 `k` 5（进二楼）→ 3（释放刷新），只停在下拉刷新 |
| `PullStatusBehavior.C()` 短路 | 进二楼 + 震动触发点直接 return |
| `SecondFloorContainerBehavior.onLayoutChild / onDependentViewChanged` after | 容器（字段 `l`）强制 GONE + alpha 0 |

新开关 `去发现页二楼`（`ui_second_floor`，默认开）；MainHook 注册 `secondfloor`（debug_skip_secondfloor 可跳过）。

---

## v1.3.8 · 「去我的页分类栏」默认关闭（2026-12-23）

- 用户要求 `去我的页分类栏`（`KEY_UI_MINE_TAB_BAR` = `ui_mine_tab_bar`）保持关闭。
- `Settings.isFeature` 对该键的默认值改成 `false`（其余开关仍默认 true）——新装/未写过 prefs 的机器默认不隐藏分类栏。
- ⚠️ 已手动开过的机器：prefs 里已存 `ui_mine_tab_bar=true`，以已存值为准 → 在面板点一下关掉（即时生效，`UI净化[即时生效] 恢复 MineSpecialTabView`）。

---

## v1.3.7 · 赚钱页左滑拦截 + 空区块轮询兜底（2026-12-23）

### 赚钱入口：文字藏了但左滑还能进赚钱页
- 根因：我的页 pager（SwipeViewPage）只有 2 页（0=音乐 MineMainFragment / 1=赚钱 KGFelxoWebFragment H5），
  旧的「免费听推广页翻页拦截」把 target=1 改写成 **pinned=2**——2 页 pager 上 `setCurrentItem(2)` 被
  ViewPager clamp 回 1 ⇒ 照样停在赚钱页（日志实证 `拦截翻页: target=1 cur=1 pinned=2 hidden=false`）。
- 改法：`pinned = 0`（钉回音乐页）。手势拖动松手 → setCurrentItemInternal(1) 被改写成 0 → 弹回；
  `hidePromoPageContent` 继续把页 1 根 INVISIBLE（拖动预览也是空白）。

### 发现页空白（kg_discovery_rec_card_ads / emc 空卡）延迟十几秒才收
- 根因：空区块收缩只挂在 preDraw + scan 上；preDraw 只在有绘制请求时回调，页面静止不重绘 ⇒
  18:30 冷启出现的空卡一直到 18:35 切页才被收（日志 18:35:28 `空区块·绘制前 收缩: emc 1080x-2 → 1px`）。
- 改法：R345 的 200ms 页面轮询里，discovery 页每 800ms 兜底跑一次 collapseEmptyFeedBlockFast
  （b7gCache 缓存 + sig 比对，成本≈0）。

---

## v1.3.6 · 我的页头部对齐 + 发现页空区块 id 修正（2026-12-23）

### 我的页（对齐 KuGouLiteModule v1.5.1 的头部处理）
| 规则 | 5.3.4 id | 语义名 |
|---|---|---|
| 我的页白卡底（新，KEY_UI_MINE_CARD） | `ivb` | userMainLayout_bg_wrapper（HomeCardConstraintLayout，带右上豁口白卡） |
| 我的页福利入口（并入） | `ivc` | userMainLayout_func_content（那一行 60dp 容器，只藏 iwg 会留 60dp 空白） |
| 我的页一年卡（新） | `ixp` / `ixq` / `ixr` | user_invite_friend_new_ui_container / win_vip / win_vip_new |

### 发现页「去空白区块」失效修复
`collapseEmptyFeedBlock / collapseEmptyFeedBlockFast / scan` 里写死的 5.3.1 feed 列表 id `b7g`
在 5.3.4 已换名 → `b85`（discovery_recycler_view，layout kg_discovery_fragment）。
新增 `FEED_RECYCLER_IDS = [b85, b7g]` + `isFeedRecycler()` / `findFeedRecycler()`，三处入口全部改走它。
效果：① 空区块重新能被识别收缩；② 被「搜索推广卡片」藏掉的 DiscoveryTmeAdsView（986x370）所在 item
变成无内容 item 后被收成 1px（此前 item 容器仍在占位 → 发现页一大片空白）。

---

## v1.3.5 · 修 v1.3.4 过签空转（ctx 守卫）(2026-12-23)

**v1.3.4 翻车根因**：v1.3.4 的 `hookGetPackageInfo` 用 `chain.thisObject as? Context` 取 Context 再判开关 ——
但 `ApplicationPackageManager` **不是 Context**（内部字段 mContext），取到永远 null ⇒ `stabilizeSignatures()` 一次都没跑
（日志实证：装完钩子后 `防检测自检` 仍是 `sig-602869421` = 重签证书 hash，且启动时仍触发 `拦截检测跳转 voo/v-ddd50401`）。
「首见签名缓存」在老版本里其实也一直空转（同一处守卫）。

**修法**：`contextOf()` 反射 `ApplicationPackageManager.mContext` 拿 Context；拿不到时 `bypassEnabled = true`
（不因为取不到 ctx 就放掉过签，与 KuGouLiteModule 的 SignatureBypass 一致 —— 它本来就不带开关判断）。
`stabilizeSignatures` 现在真的把自包签名换成原版 DER（`Signature(原版DER).hashCode() = -664018640`，重签证书 = -602869421）。

**验证**：重启后日志应出现 `防检测: 签名→原版DER (hash=sig-664018640)`，`防检测自检 … sig-664018640`，
且不再出现 `拦截检测跳转 https://activity.kugou.com/voo/v-ddd50401/index.html`。

---

## v1.3.4 · 5.3.4 过签（官方原版证书）补全（2026-12-23）

**根因**：手机上 HKP 外部模块加载的是「已安装的 com.bldf1.kugoulite.plus」= **v1.3.1**（`规则 id 集合预建 29 个` = v1.3.1 的 29 个 id，日志命中 c6x / ivf 全是 5.3.1 的 id）。
5.3.4 资源 ID 全量换了一遍（赚钱 tab→dl3、免费听 tab→dl4、免图标→dgt…），v1.3.1 的规则一个都命中不了 ⇒ 赚钱 / 免费听看起来「失效」。

**本版改动：过签（IntegrityBypass.kt）**
- 5.3.4 的 `libj.so right_signature_or_exit` 硬编码 `MD5(证书DER)=fe4a24d80fcf253a00676a808f62c2c6`，
  旧版「首见签名缓存」缓的是重签后的证书 ⇒ 比对必挂。
- 改为把 `getPackageInfo / getCurrentPackageInfo / getInstalledPackages`（含 ParceledListSlice）里
  自包 `PackageInfo.signatures` 统一换回**官方原版证书 DER（621B）**；无原版证书时才退回首见缓存。
- 补齐 5.3.4 过签三件：`DetectUtils.a(Context)` 短路、`e()` 恒 true、`c(Context)` 置静态标志 `a=true`；
  `com.cmic.sso.sdk.e.u.a(Context,String)` 返回原版 DER；`ContextImpl.startActivity` 拦
  `kugou.com/voo/v-ddd50401` 检测跳转。
- `MainHook` 把 `defaultClassLoader` 传给 `IntegrityBypass.install(this, classLoader)`。

**验证**：装机后看 HKP 日志 `防检测(过签) 安装完成: packageManager=.. detectUtils=3 cmic=1 jumpBlock=2 origDer=621B`。
`防检测自检` 两次 hash 应等于原版证书 hashCode（非重签证书）。

---

## v1.3.3 · 5.3.4 资源 ID 二次校准（2026-12-23）

v1.3.2 把大量"对不上"的规则直接清空了 ID；按 5.3.4 的语义化资源名表（`nl/i`）重新核对后，
这些控件在 5.3.4 其实**都在，只是换了 id**。本版逐条重新对齐，并修掉两处 v1.3.2 的误伤。

### 我的页（abs / abu / aez）
| 功能 | 5.3.4 id | 语义名 |
|---|---|---|
| 赚钱 tab | `dl3` | kg_music_b_button（TwoViewSwitchLayout 内） |
| 搜索图标 | `f73` | main_search_btn |
| 「免」图标 | `dgt` | kg_listen_free_button |
| 会员角标 / 会员图标 | `c71` / `c72` / `izb` | imgUserVip / imgUserVip_layout / user_vip_symbol |
| 等级勋章 | `iy1` | user_medal_entry_layout |
| 顶栏红点 | `c70` / `irs` / `f75` | imgUserMsgCount / txtUserMsgCount / main_setting_red_point |
| 福利入口 | `iwg` | user_center_task_container |
| VIP 过期胶囊 | `iwh` | user_center_vip_tip_container |
| 我的页免费听条 | `bt2` | free_mode_layout_container |

⚠️ 修正 v1.3.2 两处误伤：
- `c6x` 在 5.3.4 是顶栏「信息中心」图标（旧「会员角标」规则会把它藏掉，信息中心消失）
- `ivf` 在 5.3.4 是 `userMainLayout_user_content`（整块头像+昵称区），旧「等级勋章」规则会把整个头部藏掉

### 发现页（ab7）
- 免费听 tab：`dl4`（kg_music_c_button）；乐库 tab 是 `dl3`（与我的页「赚钱」同 id，由 ancestorClass=TwoViewSwitchLayout 区分）

### 搜索页（b64 / b67）
- 推广 Banner：`gw_`（search_main_banner_layout）
- 推广指示器：`gw9`（search_main_banner_indicator）
- 频道推荐区：`gwg`（search_main_channel_layout）

### 播放页
- 「咱一起自律」频道入口：`dqy`（kg_player_channel_layout）
- 书签（收藏）：`dup` / `duq`（kg_player_song_fav_iv / fav_webp），父容器门禁 `dt9` → `dvr`

### 区块标题
- `isSectionTitleId` 补 `b72`（5.3.4 的 discovery_card_title 槽位，频道推荐 / 推荐卡标题）

### 仍待确认
- 淘宝推广条 / 天猫活动卡容器、发现页 Banner 槽位、VIP 去看看残条、播放页「每周福利」与「随性分享」的容器 id 在 5.3.4 未找到对应（文本规则仍在，整卡可能残留）
- 设置页根 id 仍是 5.3.11 的 `av7`

---

## v1.3.2 · 5.3.4 适配（2026-12-23）

目标应用改为 **酷狗概念版 5.3.4（versionCode 11640）**。

### 结论：5.3.4 与 5.3.1~5.3.11 的资源 ID **大面积错位**（同名不同物），必须重新映射

逐条比对 `aapt2 dump resources` + 全量 AXML 解析后确认的典型错位：

| 5.3.1~5.3.11 | 语义 | 5.3.4 实际 |
|---|---|---|
| `fv5` | 底栏本体 | **弹窗里的 Guideline**（0.651 分隔线） |
| `asz` / `at0` | tab 容器 / 发现文字 | 聊天页的 TextView / ImageView |
| `fke` / `fkg` / `fkb` | 播放钮 / 底色 / 转盘 | 全选条（`fkg` 文本是「全选」） |
| `dg3` / `dg0` / `dg1` / `dg4` | 免图标 / 底板 | **歌曲列表项**（「齐秦」「月亮代表我的心」） |
| `f5l` / `c69` / `c6c` | 我的页搜索 / 信息中心 / VIP 胶囊 | 未知 FrameLayout / 识曲页图标 / **整页 SlowSmoothSwipeViewPager** |
| `bsd` | 我的页免费听条 | **FPS 显示器**（`60.00 FPS`） |
| `at6`/`at7`/`at8` | 底栏角标 | 无关控件 |
| `gu7`/`gu8`/`gue` | 搜索页 Banner/指示器 | **播放页 3D/AR 场景视图** |
| `dk8`/`dkd`/`dkc` | 顶栏 tab | 「我要免流量」按钮 / 聊天「已读」 |

若照搬旧 ID，会把这些页面**误藏/误改**（尤其 `c6c` 会藏掉整页、`gu8` 会拆掉 3D 场景）。

### 本版改动

**底栏（FloatingTabBar / V2）** —— 5.3.4 真实层级：
```
fx4(ConstraintLayout 底栏外层, 90dp)
 ├ fm2(FrameLayout) → fm1(HnVisualEffectLayout) → fm3(实心底 View)
 ├ atl(FrameLayout，tab 区域)
 │   ├ atm(RelativeLayout) → atn(NavigationImageButton) + ato("发现")
 │   └ atp(RelativeLayout) → atq(NavigationImageButton) + atr("我的")
 │        └ atu/atv(角标容器) → att/ats(数字/文字) / atw(红点)
 └ fly(RelativeLayout 转盘) → flx(封面) + flz(CircleProgressBar) + flw(KGImageView)
```
- `CHAIN` = `ato → atm → atl`；`BAR_ID` / `FILL_HOST_ID` = `atl`
- `HOST_FILL_IDS` = `fm3`；`BG_CLEAR_IDS` = `atl / atm / atp / fx4`
- 转盘 = `fly`（回退 `flw`）；底栏底色 = `fm3`
- 底栏几何（高 90dp=270px、胶囊 62dp、侧边 16dp、转盘中心对齐）与 5.3.1 一致，未改参数

**界面净化（UiCleaner）** —— 按 5.3.4 重新制导，**无法确证语义的规则一律清空 ID**（宁可漏藏也不误伤）：
- 保留/重建：TAB 角标 → `atu/att/atw/atv/ats`；书签 → `dt_/dta/dtb/dtc`
- 清空（5.3.4 同名 ID 已属其它控件）：`dg3`/`dg0`/`dg1`/`dg4`、`f5i`/`f5l`、`isw`、`ipb`、`c6c`、`f96`、`gu8`、`gu7`、`gue`、`dkd`、`bsd`、`dq4`、`dq6`、`i4z`、`ela`、`bnr`/`fmx`（淘宝/天猫爬升白名单）
- 停用：`yk`（去创作按钮 ID 门禁）、`g93`（下拉刷新检测）、`dg0` 底板中和逻辑

**类名**（5.3.4 实际包路径）：
- `…home.discovery.card.presenter.DiscoveryCardPresenter`
- `…home.discovery.widget.DiscoveryVerticalKGRecyclerView`
- `…app.ads.tme.views.TmePlayerVideoAdsView`

其余类（`MediaActivity` / `SplashActivity` / `ForeSplashActivity` / `DiscoveryBaseFragment$q` / `floor.b` / `ChannelPostGuideNotice` / `SwipeViewPage` / `ViewPager` / `SlowSmoothViewPager` / `FragmentViewHome` …）与 5.3.4 一致，未改。

### 安装方式（本机走 HKP，无 LSPosed）

酷狗 5.3.4 由 **HKP 2.0-281** 注入（`assets/hkp/`）。HKP 支持外部模块：
```
/data/data/com.kugou.android.lite/files/hkp/   或
/sdcard/Android/data/com.kugou.android.lite/files/hkp/
  └ external_module.cfg      ← 内容：com.bldf1.kugoulite.plus
```
安装本模块 APK 后写入该文件（已自动写入），强停酷狗再打开即可；也可把模块 APK 放进
`assets/hkp/modules/com.bldf1.kugoulite.plus.apk` 内嵌进酷狗包（一并提供）。

### 已知限制

- 5.3.4 的「发现页顶栏」只有 发现 / 我的 两个 tab，**没有**免费听 tab，相关规则在 5.3.4 无可藏目标
- 我的页顶栏图标区（搜索/信息中心/设置）在 5.3.4 的布局中未定位到稳定 ID，对应规则本版停用
- 搜索页 Banner / 频道推荐区在 5.3.4 的容器 ID 未确证，本版停用，避免误伤 3D 场景
- 以上需真机逐页 dump 后再补，见下个版本

---

## v1.3.1

适配酷狗概念版 **5.3.11**（versionCode 11614），兼容 5.3.1 ~ 5.3.11。

### 5.3.11 适配结论
逐页 dump 比对（发现 / 我的 / 搜索 / 播放 / 设置 / 账号与绑定设置），
**资源 id 与 5.3.1 基本完全一致**，无需重定位：

| 元素 | id | 5.3.11 |
|---|---|---|
| 顶栏三 tab | dk8 / dkd / dkc | ✓ |
| 免费听图标 | dg3 | ✓ |
| 底栏本体 / 红点 / 转盘 | fv5 / at8 / fke | ✓ |
| 我的页 搜索 / 设置 | f5l / f5m | ✓ |
| V 角标 / 会员徽章 / 勋章 | c6x / c6d·iuk·ium / ivl·ivn | ✓ |
| 搜索 Banner / 指示器 | gu6 / gu7 | ✓ |
| 账号设置三入口 | 实名认证 / 登录设备管理 / 账号注销 | ✓ 坐标一致 |

实测（5.3.11）：发现页 / 我的页 / 播放页 / 设置页 净化正常，
实名认证可正常打开 H5（R369 修复有效）。

### 本版修复
- 二级页整屏黑屏（藏底栏承载层改为按高度定位 + 只藏本体）
- 二级页转盘与发现页/我的页**位置逐像素对齐**（圆心 2510）
- 从二级页返回主页后「胶囊 + 转盘全部消失」
- 从详情页（`*Detail*` Fragment）进入时未隐藏胶囊
- 返回主页胶囊恢复约 5s → **0.35s**
- 账号设置里「实名认证 / 登录设备管理 / 账号注销」点不动
  （移除过宽的 WebActivity 类名拦截）
- 播放页「换场景」面板呼不出（恢复「播放页零操作」：跳过净化扫描与 cover 轮询）
- 播放页「播放器样式 → 立即使用」点不动（底栏透明拦截区吞掉底部触摸）
- 「设为铃声」点不动（误把收费拦截页 FeeInterceptWebActivity 列入黑名单）

### 已知限制
- 下拉刷新提示在 **LSPatch 重打包版** 上回弹异常（原版 APK + LSPosed 正常），
  属宿主环境差异，与模块无关（已用三种模块状态 + 完全卸载交叉验证）。

---

## v1.3.0

适配酷狗概念版 **5.3.1**。该版本把界面元素的资源 id 大范围重命名，
旧规则要么失效、要么误伤，本版逐项重新定位并修复。

### 新增

- **连父藏安全阀**：`hideParentLevels` 是硬编码层数，宿主改版一旦改变层级就会多爬一层、
  命中整页容器。现在连父后若目标高度 ≥ 屏幕 80% 且超过命中节点自身 3 倍，判定为
  「整页级容器」直接放弃，并记录 `连父安全阀拦截`。保护全部 6 条带该参数的规则。

### 修复（误伤）

- **播放页控件整体消失**：「随性分享」规则按 2 层连父，5.3.1 层级少一层后直接爬到
  全屏 ConstraintLayout 并隐藏，整个播放页只剩 3D 背景。已改为 1 层。
- **「播放器样式」页预览图被藏光**：书签的短 id（`cdy` / `dt_` / `dta`）被该页复用做模式
  预览图，一秒内被藏 12 个。书签规则增加位置门禁（x > 72% 屏宽、y 在 3%~14% 屏高）。
- **「我的」页头像空白**：头像 id（`c6_` / `c6a`）被「顶栏红点」和「VIP过期胶囊」误当目标。
  红点规则去掉 `c6_`，VIP 胶囊改用 `c6c`。
- **「我的」页信息中心图标消失**：`c69` 早年误认成「免图标」写进了免费听图标规则，
  已移除（免图标真身是 `dg3`）。
- **「最近播放」列表只剩封面**：`ezg` 在歌曲列表项里复用，而「搜索结果VIP条」配的
  `requireActivityName` 在 setId / 挂载路径上从未被检查。现已在三条路径全部补齐，
  属引擎级修复，对所有配了页面门禁的规则生效。
- **发现页「乐库」偶尔消失**：「我的页赚钱tab」的 `requireMinePage` 在 setId 阶段判定
  不可靠。改用 `curPageId` 页归属（发现页 = discovery、我的页 = main）。

### 修复（闪现）

- **信息流「免费听」「频道推荐」区块显示几秒才消失**：`onTextSet` 里两条区块规则把标题
  id 写死成 `b6b`，而 5.3.1 是 `b6d`，setText 阶段全部跳过，只能等 4 秒周期扫描。
  新增 `isSectionTitleId()` 统一判定，替换全部 4 处硬编码。
- **评论页广告闪一下**：原来只藏了「广告」文字、没藏卡片本体。广告本体是
  `CommentGDTAdsView`（广点通 SDK 专属 View），已连父 3 层 + 类名兜底藏掉。
- **分离还原导致「藏了又出现」**：视图从窗口分离时无条件还原，若内容没变就是白闪一次。
  现在内容仍命中规则就不还原。
- **播放页动画广告播几秒才消失**：类名规则只能等扫描，已在挂载 / setId 阶段补即时判定。

### 修复（失效）

- 「我的」页搜索图标（`f5i` → `f5l`）、福利入口（新增 `isw`）
- 发现页顶栏「免费听」tab 隐藏、「乐库」保留
- 搜索页 VIP 推广条（`ezd` → `ezg`）、翻页指示器小点（`gu4` → 新增 `gu7`）
- 底栏红点（`at8`）

### 移除

- **设置页「福利」区块净化规则**：按用户要求移除。福利中心 / 活动中心 / 鹅票票 /
  酷狗商城 / 唱片店 / 听歌免流量 六个入口恢复原生显示。

### 已知限制

- 「最近播放」等列表页顶部的「会员1天后过期」推广条未做清理：它与歌曲列表项共用
  `ezg` / `ezd`，宽度和位置完全一致，无法用几何特征区分，强行清理会把整个列表藏掉。
  取舍：列表可读性优先。

---

## v1.2.4

### 修复

- **播放页「换场景」面板弹不出**：播放页的 3D 场景 pager 同样继承 `base.ViewPager`，
  被主页面翻页跟踪钩子一并命中，点换场景时执行了底栏重排与门禁隐藏，导致面板根本不被创建。
  现给翻页跟踪加主 pager 门禁（只处理 `MainFragmentViewPage`），其余 pager 一律原样放行。

### 优化

- **打开「收藏 / 最近 / 本地 / 已购 / 个人主页」时的瞬间卡顿**：冷启后首次打开「最近」
  （583 首）实测长帧 109ms（模块停用基线 29ms）。经五轮优化，掉帧率由 18.7% 降至 9~10%：
  - 画前扫描窗口 2500ms → 700ms（原窗口内**每帧**跑一次全树扫描，频次降约 65%）
  - 挂载时按 int id 预筛，非规则目标不再查询资源名（95 分位 109ms → 73ms）
  - 无净化目标的列表页整页跳过（68ms 级 → 65ms）
  - 按需计算 `isOwnPanel`，不再对每个 TextView 爬祖先链
  - `preHideTree` 节点预算 150 → 80；`safeScan` 拆分，白屏探测与免费听补扫移出主帧

### 其它

- 净化规则新增 `pageIds` 页面归属能力，为「按页只跑该页规则」打底
- `debug_skip` 二分开关补齐网络层与调度骨架，可完整「虚拟停用」模块做对照排查

## v1.2.3

### 修复

- **设置页三行标题被误藏**：搜索推广规则的「广告/推广」短词全 app 匹配，把隐私设置页
  「定向广告推送」「互动广告管理」「广告应用下载清单」三行标题藏掉，只剩开关和箭头。
  规则新增 `excludeTextKeywords`（文本命中即跳过整条规则）与 `requireActivityName`
  （只在指定 Activity 生效）两个通用门禁，三条搜索规则收紧到搜索页，设置页三处标题加排除。
- **后台回前台再次进入启动页**：真正的元凶是 `ForeSplashActivity`（前台切入专用启动页）。
  按进程启动时长区分冷启动与回前台，回前台直接跳主界面。冷启动行为不变；
  回前台仍可能闪过 1 帧启动图（宿主在 onCreate 内已画好，已知残留）。
- **播放页「换场景」面板弹不出（部分机型）**：面板三张场景卡都带「限免」标签，
  弹窗拦截的关键词（免费领取/福利/活动等）把它整层拦掉。已加「切换场景」白名单，
  setContentView 标记 / show / addView / 强制关闭防线四处判定全部排除。
- **个人主页「收藏」子 tab 无法进入**：免费听推广页翻页拦截的页数门禁假设
  "3 页 SwipeViewPage = 我的页内嵌推广页"，但个人主页的故事子 tab 也是 3 页，
  点「收藏」（index 1）被改写钉到别的页。现增加祖先链判定：pager 祖先含
  FragmentViewHome 主容器才拦截，否则放行。

### 优化

- **个人主页/收藏卡顿**：周期巡检由 4s 降为 8s，且门禁重算与全树扫描交替执行，
  主线程单次占用与频率双双减半（实测单次扫描平均 8.45ms → 1.37ms，峰值 14ms → 9.5ms）。

### 其它

- 新增全模块 hook 的 `debug_skip_*` 运行时二分开关（读宿主 SP），便于日后排查同类问题。
- 删除死代码 `isPlayerHeader`。

## v1.2.2

### 修复

- **播放页「更多」菜单点开一次后再也打不开**：弹窗拦截词里含"充值""续费"，而该菜单顶部有"会员1天后过期，续费享完整畅听"、右上角有"¥1续费"，导致整个菜单被当作推广弹窗拦掉。已从拦截词中移除这两个页面内常见词。
- **播放页切歌后顶栏残留半透明标题**：书签容器 `dt7` 隐藏时开启了"alpha 保险"（把 alpha 置 0），打断了宿主切歌时的淡出动画。已去掉该保险。
- **播放页书签**：改用 `INVISIBLE` 占位隐藏 —— 视觉上消失、布局仍占位，标题栏保持左右对称，标题自然居中，不再需要位移补偿。
- **冷启动崩溃**：`addViewInLayout` 的 hook 未透传 boolean 返回值，框架强转时抛 `ClassCastException`。已修复。
- **发现页听歌识曲被误伤**：`dln` 是跨页复用 id（播放页=书签、发现页=听歌识曲），已回退按 id 隐藏。

### 说明

- 冷启动与进入播放页时，顶栏仍可能有一帧闪现（规则接管前的固有延迟），已确认可接受。

## v1.2.1

### 修复

- **悬浮底栏跑到屏幕上方**：几何参数用的是相对父容器顶部的 `TOP` + `topMargin`，
  在父容器是整屏容器的机型上会把胶囊顶到屏幕最上面。改为 `BOTTOM` 贴底
  （保留原版 10dp 底部间距），并让 LayoutParams 按原类型克隆，不再假定父容器是 FrameLayout。
- **胶囊右侧显示不全**：宽度基准改为「父容器宽 / 屏幕宽」取较小值，避免父容器比屏幕宽时右边缘超出。
- **搜索页只保留中间圆形封面**：二级页隐藏胶囊后把转盘单独显示在窗口顶层，
  播放页收回；从播放页返回会重新显示。

## v1.2

### 修复

- **搜索页「查看更多单曲」切到「歌曲」却显示视频列表**：免费听推广页的翻页拦截原先只判断
  「类是 `SwipeViewPage` 且翻向第 1 页」，而搜索页的 tab 容器**是同一个类**（实测 8 页），
  点「歌曲」时被改写成第 3 页，列表于是渲染成视频数据。现加页数门禁：只有目标 pager
  （我的页内嵌推广页，3 页以内）才拦截，搜索页直接放行。

### 新增

- **搜索页只显示中间圆形封面**：进入搜索页时整条胶囊隐藏，只把中间的转盘单独挂到窗口顶层
  显示；离开时按原位置装回。播放页等其它二级页经过容器判定排除，不受影响。
- **去搜索页频道推荐**：隐藏搜索页默认页下方的频道推荐区（推荐 / 周榜 / 次元… tab 及卡片列表）。
- **去频道发帖引导条**：在创建点拦截频道详情页的「发帖引导」浮层。

### 优化

- **底栏 / 发现页文字角标**：在原有 `at6` 基础上补充 `at7`。
- **悬浮底栏点击穿透**：胶囊区域现在会消费触摸，点胶囊空白处不再误触底下的卡片。

## v1.1

### 新增

- **屏蔽任务 / 赚钱推广**（默认开启）：在网络层拦截「赚钱」页的任务中心与 VIP 到期提示接口
  （`youth/v1|v2/activity/task_list`、`youth/v1/account/get_vip_tips` 等），
  让 app 认为"没有任务 / 没有到期提示"。
  解决两处每天首次打开时"出现一下就自己消失"的推广元素：**金币飞入动画**与**「即将过期」提醒**
  —— 它们不在页面视图树里（或是一次性动画），视图层规则拦不住，只能从数据源头消除。
  面板「界面净化」组新增同名开关，可随时关闭。

## v1.0

首个开源版本。

### 功能

- **自动领取 VIP**：启动时自动调用官方接口领取每日听歌会员；可选自动升级为概念版 VIP；可自动完成听歌任务
- **界面净化去广告**：按控件独立开关，覆盖 **发现页 / 播放页 / 搜索页 / 我的页** 四类页面
- **悬浮胶囊底栏 + 液态玻璃**：只改宿主底栏的尺寸与轮廓，不重建 tab；搜索页自动隐藏
- **词幕歌词提供器**：把酷狗本地 `.krc`（逐字 + 翻译）投递给词幕中心服务
- **拦截广告请求**：在网络层拦截广告请求并返回空响应
- **防检测**：签名校验绕过、更新检测屏蔽（均可独立开关）

无独立界面：安装并在 LSPosed 中启用后，在酷狗概念版内**长按底栏 0.8 秒**呼出设置面板，
全部开关即改即生效、无需重启。

### 实现要点

几个值得记录的设计决定（都经过真机验证）：

- **播放页整屏广告走网络层拦**：在视图层隐藏时，整屏蒙层（1220×2169）往往已经画出来才被藏，
  会一闪而过。改为在**网络层**对广告网关接口返回"成功的空响应"，SDK 解析出"无广告" ⇒
  广告视图**压根不会被创建**。⚠️ 只能拦**路径片段**，不能拦域名 —— 广告网关与主 API 同域。
- **隐藏的同时置 `alpha = 0`（"alpha 保险"）**：宿主有时会通过我们没覆盖的路径，把已隐藏的视图
  "复活"并绘制。复活只会改 `visibility`、不碰 `alpha`，所以 alpha 也置 0 之后即使被复活也是全透明。
  该保险**按规则选择加入**，并配套 `restoreAlphaShield()` 在所有还原点还原。
- **补全挂载路径**：除 `addView` / `inflate` / `setId` 外，另 hook `addViewInLayout` 与
  `attachViewToParent`（自定义容器与列表复用走这两条）。否则这些节点会错过挂载期的预隐藏，
  只能等扫描才发现 ⇒ 闪现。
- **零闪现的三道措施**：挂载期预隐藏 → 多帧复核（复核时**没量出尺寸就不采信几何门禁**）→
  窗口级"绘制前兜底"（把变回可见的已隐藏视图在**本帧绘制之前**按回去，不触发时零开销）。
- **构建期元数据一致性校验**：面板「关于」里的仓库地址与 `module.prop` 的 `source` 由 gradle
  任务 `verifyModuleMeta` 强制一致，不一致直接构建失败。
- **性能**：净化引擎只做增量扫描；实测重负载滚动下 `gfxinfo` 无丢帧（99 分位 ≈11ms）。

### 分发说明

- **release 包使用专用签名**，签名稳定 ⇒ 换机器构建也能覆盖安装更新
- 签名一经发布不可更换：后续版本的 APK 必须使用同一 keystore，否则用户无法覆盖安装
- 构建：`./gradlew :app:assembleRelease`（未提供 `keystore.properties` 时自动回退 debug 签名，
  方便他人自行构建）
