# `Pixel记账`（拾账 / TallyKeep）项目全面审计与修复报告

> 审计范围：`android-app/app/src/main/AndroidManifest.xml` 全部 35 个 Activity、`android-app/app/src/main/java/cn/localledger/app/` 全部 152 个 Kotlin 源文件、以及 `android-app/app/src/test/java/cn/localledger/app/` 全部 31 个单元测试文件。

---

## 一、冗余入口与死代码（Redundant Entries & Dead Code）

### 1.1 零引用死类与不可达遗留代码（已规划清理）
| 类型 | 文件与位置 | 说明 | 处理状态 |
|---|---|---|---|
| 死类 | `StatsChart.kt`（215 行） | 旧版柱状/饼图视图，已被 `ReportChart.kt` 完全替代，全工程零引用 | Step 2 删除 |
| 死类 | `PaymentIdentity.kt`（41 行） | 未被任何主代码或测试引用的旧支付识别辅助类 | Step 2 删除 |
| 死方法/字段 | `MainActivity.kt`（`segmentedAction`, `drawerSectionTitle`, `menuButton`, `showCalendarPage`, `gapHorizontal`, `smallButton`, `monthNavigation`, `monthArrow`, `billFilter`, `openFile`, `memoryMatches`, `showMemories`, `chooseMemoryCollection`, `memoryDetail`, `categoryDisplay`, `showCapture` 及 `memorySearch`, `memoryCollection`, `memoryOffset`, `PAGE_SIZE`） | 旧版单页架构遗留的不可达私有方法与记忆浏览器（入口已移除，仅保留导入，无查看入口） | Step 2 删除 |
| 死方法 | `AssetsActivity.kt:1518-1602` (`budgetTransferDialog`) | 标记 `@Suppress("unused")` 的旧版月度预算转移弹窗 | Step 2 删除 |
| 死方法 | `AccountOverviewController.kt:795-926` (`accountIconLabel`, `showAccountIconPicker`, `dialogField`, `dialogChoice`, `optionalDay`) | 未被调用的旧弹窗辅助方法 | Step 2 删除 |
| 死方法 | `ManualEntry.kt:181-186, 1676-1681` (`CameraIconDrawable.setTintColor`, `visibleCategories`) | 标记 `@Suppress("unused")` 的未使用方法 | Step 2 删除 |

### 1.2 分裂的侧边栏抽屉
- `MainActivity.kt:496-531` 与 `AssetsActivity.kt:357-390` 各自维护了不同的侧边栏抽屉菜单：`AssetsActivity` 独有「资产趋势与分布」「账户与分组排序」，但缺少「账单导入与映射」「报销管理」「标签与成员」「账单分类管理」「商户分类规则」，且初始文案仍显示「本地账本」而非账单数。 -> **Step 3 统一**。

### 1.3 重叠功能与测试锁定的重复入口（如实记录）
以下重复入口受现有单元测试契约或独立数据表结构约束，暂保留并记录：
- `SettingsActivity.kt:307, 309` (`PAGE_HOME`)：相邻的「扩展功能」与「桌面小组件数据配置」均跳转至 `SettingsDetailActivity(SCREEN_WIDGET_DATA)`（受 `XiaoxingSettingsAndAccountUiTest` 11 行契约锁定）。
- `SettingsActivity.kt:351, 355` (`PAGE_BOOK`)：顶部当前账本卡片与紧随其后的「多账本管理与切换」均打开 `BooksActivity`。
- `SettingsActivity.kt:568-812` (`PAGE_CATEGORIES`) vs `CategoryManageActivity.kt`：两处均提供收支分类列表、排序、隐藏与迁移（分别受 `BillRecognitionAndCategoriesTest` 与 `XiaoxingBudgetAndSearchUiTest` 锁定）。
- `MainActivity.kt:528` 抽屉「商户分类规则」（弹窗）vs `SettingsActivity.kt:372`（全屏 `SCREEN_CATEGORY_RULES`）：抽屉弹窗受 `Phase3UiLifecycleTest` 锁定。
- `BooksActivity.kt:55, 527-612`「回收站」（带 Lottie 的弹窗）vs `BookRecycleBinActivity.kt`（受 `XiaoxingUiAlignmentTest` 锁定）。
- `BackupExportActivity.kt` Tab 0 与 Tab 1 均包含 JSON 导入/导出按钮（受 `NavigationAndBackupUiTest` 锁定）。
- `InstallmentsActivity.kt`（`installment_plans` 表）vs `CreditInstallmentsActivity.kt`（`credit_installment_plans` 表）：两套分期数据模型并存。
- `AssetsActivity.kt:1322` (`SUBPAGE_CHART`) vs `AccountChartActivity.kt`；`AccountOverviewController.kt:565` 分组排序弹窗 vs `AssetsActivity.kt:490` (`SUBPAGE_MANAGE`) vs `AccountSortActivity.kt`。
- **孤立的记忆功能**：`BackupExportActivity.kt:340-355` 仍可导入历史记忆文字与附件压缩包，但界面层已无任何查看入口。

---

## 二、隐藏较深的入口（Deeply Hidden / Conditional Entries）

| 功能 / 页面 | 原问题与触发路径 | 处理状态 |
|---|---|---|
| `CalendarActivity` (`MainActivity.kt:1189, 1233, 1265`) | **条件性消失陷阱**：当月有账单但今日无账单，或关闭「显示日历卡片」时，今日卡片隐藏，全应用无任何其他入口可打开收支日历 | Step 3 在首页工具栏与两侧边栏新增「收支日历」入口 |
| `CreditInstallmentsActivity` | 隐藏在「账户 → 信用账户 → 信用账期与还款 → 信用分期」（4 步）或「周期记账 → 周期工具」（3–4 步），未出现在「预算与周期」中 | Step 3 在 `AssetsActivity.showManagement` 中补充「信用分期」入口 |
| `AccountChartActivity` & `AccountSortActivity` | 仅在 `AssetsActivity` 子页（3–4 步）及很少触达的 `AssetsActivity` 抽屉中，无法从 `MainActivity` 抽屉进入 | Step 3 同步至 `MainActivity` 抽屉 |
| `AccountTypeCreateActivity` 编辑/删除 | `AccountTypeSelectActivity.kt:159` 仅支持长按自定义账户类型触发编辑/删除，无任何视觉提示 | Step 3 为自定义类型行增加右侧更多按钮 |
| `ManualEntry` 齿轮设置按钮 (`ManualEntry.kt:463`) | 仅跳转 `ManualEntrySettings`（`SCREEN_MANUAL_ENTRY`），隐藏了同级的「历史备注联想」「操作栏排序」「快捷记账配置」 | Step 3 改为跳转 `SCREEN_ENTRY_OPTIONS`（记账选项总览） |
| 回收站 / 报销设置 / 预算结转设置 | 删除提示声称「可在设置中的账单回收站恢复」，但 `SettingsActivity` 中无回收站、无报销设置、无预算结转设置 | Step 3 在 `SettingsActivity.PAGE_BOOK` 补充对应入口 |
| `AnnualFeeActivity` / `QuickEntryActivity` / `ReportListActivity` / `AutoCaptureAdvanced` | 分别位于信用账期内（4 步）、默认关闭的首页快捷记账（4 步）、报表卡片底部 12sp 灰字、自动记账子页（3 步） | 如实记录 |

---

## 三、UI 界面不统一（UI & Visual Inconsistencies）

| 文件与位置 | 问题描述 | 处理状态 |
|---|---|---|
| `BillDetailSheet.kt:592` | `ui.pad(footer, 16, 10, 16, 14 + bars.bottom)` 将像素值 `bars.bottom` 再次乘以屏幕密度，导致底部留白放大 2–3 倍 | Step 4 修复为 `footer.setPadding(...)` |
| `PreSettleActivity.kt` | 全应用 35 个 Activity 中唯一未重写 `onResume()` 调用 `AppearanceSettings.refreshIfChanged(this)` 的页面 | Step 4 补齐 `onResume()` |
| `AssetsActivity.kt:468-476, 620, 819, 1333` | `iconButton` 使用 `muted` 着色且无点击波纹；3 个子页标题为粗体 18sp，而「账户管理」及 `SettingsUi.toolbar` 为常规 18sp | Step 4 统一为 `ink` 着色、波纹反馈与常规 18sp 标题 |
| `MainActivity.kt:2180-2189` (`showDrillBills`) | 仍使用旧式「‹ 返回账单」文字链 + 28sp 标题，未采用 56dp 图标工具栏 | Step 4 统一为标准 56dp 返回工具栏 |
| `MainActivity.kt:580`, `AssetsActivity.kt:129-132`, `CalendarActivity.kt:296-299` | 仍使用已废弃的 `window.decorView.systemUiVisibility` | Step 4 统一替换为 `WindowInsetsControllerCompat` |
| `RefundBrowser.kt:203-215` | 全屏弹窗未设置 `statusBarColor` 与 `navigationBarColor` | Step 4 补齐状态栏/导航栏着色 |
| `BatchBillsActivity.kt:1017-1026` | `dialog.setOnShowListener` 在 `.show()` 之后调用，导致删除确认按钮颜色样式不生效 | Step 4 改为先 `.create()` 再绑定监听后 `.show()` |
| 其他已知视觉差异（保留以兼容现有 UI 测试） | 返回图标存在 3 份重复矢量资源（`setting_ref_ic_action_back` / `account_ref_back` / `manual_entry_back`）；页面水平边距存在 8/10/12/16dp 4 种规范；部分弹窗仍混用 `android.widget.CheckBox`/`Switch`/`RadioButton`；`CandidatePopup` 使用 Service 上下文未读取 `AppearanceSettings`；`MembersActivity` 空状态用龙形 Lottie 而 `TagsActivity` 用拼图 Lottie；导入文案含旧格式名称「小布账单」 | 如实记录 |

---

## 四、逻辑与交互不统一（Logic & Interaction Inconsistencies）

| 类别 | 文件与位置 | 问题描述 | 处理状态 |
|---|---|---|---|
| 应用锁误触发 | `AppLock.kt:102-108` | `onActivityStopped` 未检查 `activity.isChangingConfigurations`，屏幕旋转或主题切换 `recreate()` 时可能误锁 | Step 5 增加 `!activity.isChangingConfigurations` 判断 |
| 表单草稿丢失 | `BudgetsActivity.kt:89-93` | `onResume` 无条件重建当前页面，用户在创建/编辑/转移预算时切出应用再返回会丢失未保存输入 | Step 5 仅在 `LIST`/`DETAIL` 且 `pausedSinceCreate` 时刷新 |
| 弹窗校验误关闭 | `BooksActivity.kt:494`, `CurrenciesActivity.kt:321,403`, `ImportManageActivity.kt:542,612`, `TagsActivity.kt:301`, `MembersActivity.kt:224` | 校验直接写在 `Builder.setPositiveButton` 回调中，输入不合法时弹窗自动关闭并丢失已填内容 | Step 5 改为 `.create()` + `setOnShowListener` 校验通过后再 `dismiss()` |
| 多账本隔离漏洞 | `PreStore.kt:210-213`, `RecurringStore.kt:304`, `MainActivity.kt:476-488,1166`, `AssetsActivity.kt:277-289`, `BookRecycleBinActivity.kt:365` | 1) `PreStore.list()` 将 `book_id=''` 泄露给非默认账本；2) `RecurringStore` 未排除 `is_deleted=1` 的已删账本；3) 侧栏账单数及关联退款回退查询未按当前账本过滤；4) 永久删除账本文案与实际归入默认账本逻辑不符 | Step 6 修复（另记录 `BudgetStore`/`LoansActivity`/`ReimbursementStore`/`SearchActivity` 仍为全局作用域） |
| 多币种换算不统一 | `MainActivity.kt` (`showBills`, `showStatistics`, `showDrillBills`, `triggerQuickEntry`), `SearchActivity.kt`, `AssetsActivity.kt:1027-1062`, `LedgerWidgets.kt` | `showStatistics` Tab 0 未换算而 Tab 1-5 经 `ReportEngine` 换算导致同卡总计矛盾；首页、搜索、明细钻取、小组件未按 `CurrencyStore.convertToBase` 换算；快捷记账未写入账户币种导致外币账户入账失败；外币账户详情硬编码 `¥` | Step 7 修复（`CalendarActivity` 按测试契约保留 `¥` 符号） |
| 金额校验、详情交互与小组件刷新 | `EditBillDialog.kt`, `TransferDetails.kt`, `InstallmentsActivity.kt`, `AssetsActivity.kt:1133,1219,1492`, `BudgetDetailScreen.kt:532`, `BillRecycleBin.kt`, 及各业务 Activity | 1) 多处绕过 `MoneyValues.parse` 导致空输入弹出 `保存失败：null`；2) `AssetsActivity:1133` 普通账单删除失败提示「转账不存在」；3) `BudgetDetailScreen` 点击账单直接弹编辑而非 `BillDetailSheet`；4) 15+ 数据变更路径缺少 `LedgerWidgets.refreshAllAsync` | Step 8 修复 |

---

## 五、修复提交与验证记录

### 提交历史
- `ff7f22a` — `docs: record full codebase audit report`
- `b1c7a61` — `refactor: remove dead classes and unreachable legacy methods`
- `1ac5d28` — `fix: surface hidden entries and unify sidebar drawers`
- `31d6733` — `fix: unify UI bars, BillDetailSheet inset, and dialog button styling`
- `776379b` — `fix: prevent AppLock spurious lock, budget form reset, and invalid dialog dismiss`
- `25b7128` — `fix: enforce active-book isolation and align book-deletion copy`
- `1bce361` — `fix: unify multi-currency conversion and quick-entry currency handling`
- `a4caac7` — `fix: unify bill validation, detail sheet, deletion UX, and widget refresh`

### 最终构建与单元测试验证
执行命令：`.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --offline --no-daemon`
- **构建状态**：`BUILD SUCCESSFUL`（`compileDebugKotlin` **0 错误、0 警告**）
- **单元测试**：`161` 项测试全部通过（`failures: 0`、`errors: 0`、`skipped: 0`）
