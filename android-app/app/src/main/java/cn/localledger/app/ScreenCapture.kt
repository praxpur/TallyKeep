package cn.localledger.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Collections
import java.util.IdentityHashMap
import java.util.LinkedHashSet

open class ScreenCapture : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var scheduled = false
    private var visited = 0
    private val prelude = HashMap<String, Prelude>()
    private val ruleCache = HashMap<String, AutoCaptureAdvanced.PackageRule>()
    private var customPkgsPrefs: SharedPreferences? = null
    private var listenerRegistered = false
    private var rulesDirty = true
    private var lastRulesJson: String? = null
    private var lastRulesRefreshAt = 0L

    @JvmField
    internal var customPackageParseCount = 0

    private val rulesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        rulesDirty = true
    }

    private var lastKey = ""
    private var lastAt = 0L
    private var lastWechatKey = ""
    private var lastWechatAt = 0L
    private var lastAlipayKey = ""
    private var lastAlipayAt = 0L
    private var wechatMatchedThisPass = false
    private var alipayMatchedThisPass = false

    private class Prelude(val order: String, val merchant: String, val at: Long)

    private fun ensurePrefsListener() {
        if (customPkgsPrefs == null) {
            customPkgsPrefs = getSharedPreferences(PREF_CUSTOM_PKGS, MODE_PRIVATE)
        }
        if (!listenerRegistered) {
            customPkgsPrefs?.registerOnSharedPreferenceChangeListener(rulesListener)
            listenerRegistered = true
        }
    }

    private fun getRuleCache(): Map<String, AutoCaptureAdvanced.PackageRule> {
        val now = SystemClock.uptimeMillis()
        if (!rulesDirty && lastRulesJson != null && now - lastRulesRefreshAt < RULES_REFRESH_THROTTLE_MS) {
            return ruleCache
        }
        ensurePrefsListener()
        val raw = customPkgsPrefs?.getString(KEY_PKG_RULES, "") ?: ""
        if (!rulesDirty && raw == lastRulesJson) {
            lastRulesRefreshAt = now
            return ruleCache
        }
        ruleCache.clear()
        for (rule in AutoCaptureAdvanced.getCustomPackages(this)) {
            ruleCache[rule.packageName] = rule
        }
        customPackageParseCount++
        lastRulesJson = raw
        lastRulesRefreshAt = now
        rulesDirty = false
        return ruleCache
    }

    open fun supported(pkg: String?): Boolean {
        if (pkg == null) return false
        val rule = getRuleCache()[pkg]
        if (rule != null) return rule.enabled
        return WECHAT == pkg || ALIPAY == pkg || ShoppingPaymentParser.APPS.containsKey(pkg)
    }

    private fun resolveSource(pkg: String): String? {
        val builtin = ShoppingPaymentParser.APPS[pkg]
        if (builtin != null) return builtin
        val rule = getRuleCache()[pkg]
        return if (rule != null && rule.enabled) rule.label else null
    }

    @Suppress("unused")
    private fun withDefaultCategory(
        source: String,
        direction: String,
        suggestion: AutoCategory.Suggestion?
    ): AutoCategory.Suggestion? {
        if (suggestion == null || suggestion.category.isNullOrEmpty() || "other" == suggestion.category) {
            val defCat = AutoCaptureAdvanced.getDefaultCategory(this, source, direction)
            if (defCat.isNotEmpty()) {
                val reason = if (suggestion != null && !suggestion.reason.isNullOrEmpty()) {
                    suggestion.reason + "（已应用默认分类）"
                } else {
                    "已应用来源默认分类"
                }
                return AutoCategory.Suggestion(defCat, reason)
            }
        }
        return suggestion
    }

    private fun clearActivePageDedup() {
        lastWechatKey = ""
        lastWechatAt = 0L
        lastAlipayKey = ""
        lastAlipayAt = 0L
        lastKey = ""
        lastAt = 0L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        ensurePrefsListener()
        rulesDirty = true
        val info = serviceInfo
        if (info != null) {
            info.flags = info.flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            serviceInfo = info
            val isTool = Build.VERSION.SDK_INT >= 31 && info.isAccessibilityTool
            Log.d("PaymentCapture", "serviceConnected flags=${info.flags} caps=${info.capabilities} tool=$isTool")
        }
        if (!scheduled) {
            scheduled = true
            handler.postDelayed(inspect, 400)
        }
    }

    private val inspect = Runnable {
        scheduled = false
        inspectActiveWindow()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val p = e.packageName ?: return
        val pkg = p.toString()
        if (!supported(pkg)) {
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                packageName != pkg &&
                "com.android.systemui" != pkg
            ) {
                clearActivePageDedup()
            }
            return
        }
        if (!scheduled) {
            scheduled = true
            handler.postDelayed(inspect, 450)
        }
    }

    @Suppress("DEPRECATION")
    open fun inspectActiveWindow() {
        val candidates = ArrayList<AccessibilityNodeInfo>()
        val candidateSet = Collections.newSetFromMap(IdentityHashMap<AccessibilityNodeInfo, Boolean>())
        val active = rootInActiveWindow
        var activeWindowId = -1
        if (active != null) {
            active.refresh()
            activeWindowId = active.windowId
            candidates.add(active)
            candidateSet.add(active)
        }
        try {
            val windows = windows
            if (windows != null) {
                for (w in windows) {
                    if (w == null) continue
                    if (active != null && activeWindowId >= 0 && w.id == activeWindowId) continue
                    val wr = w.root
                    if (wr != null) {
                        if (!candidateSet.add(wr)) continue
                        if (active != null && activeWindowId >= 0 && wr.windowId == activeWindowId) {
                            try {
                                wr.recycle()
                            } catch (_: RuntimeException) {
                            }
                            continue
                        }
                        val wPkg = wr.packageName
                        if (wPkg == null || !supported(wPkg.toString())) {
                            try {
                                wr.recycle()
                            } catch (_: RuntimeException) {
                            }
                            continue
                        }
                        wr.refresh()
                        candidates.add(wr)
                    }
                }
            }
        } catch (_: RuntimeException) {
        }
        if (candidates.isEmpty()) return
        try {
            wechatMatchedThisPass = false
            alipayMatchedThisPass = false
            val seenWindows = HashSet<String>()
            val seenPkgs = LinkedHashSet<String>()
            for (root in candidates) {
                val pkg = root.packageName ?: continue
                val packageName = pkg.toString()
                if (!supported(packageName) || !AutoSettings.pageEnabled(this, packageName)) continue
                val windowId = root.windowId
                if (windowId >= 0 && !seenWindows.add("$packageName|$windowId")) continue
                val text = extractText(root, true)
                val visibleTrimmed = text.trim()
                if (visibleTrimmed.isNotEmpty()) {
                    val dedupTag = "$packageName|$windowId|v|${text.length}"
                    if (seenPkgs.add(dedupTag) && handleCapturedText(packageName, windowId, text)) break
                    if (WECHAT == packageName && wechatMatchedThisPass) break
                    if (ALIPAY == packageName && alipayMatchedThisPass) break
                }
                if (visibleTrimmed.length < 80) {
                    val fullText = extractText(root, false)
                    if (fullText.length > text.length && fullText.trim().isNotEmpty()) {
                        val dedupTag = "$packageName|$windowId|f|${fullText.length}"
                        if (seenPkgs.add(dedupTag) && handleCapturedText(packageName, windowId, fullText)) break
                        if (WECHAT == packageName && wechatMatchedThisPass) break
                        if (ALIPAY == packageName && alipayMatchedThisPass) break
                    }
                }
            }
            if (!wechatMatchedThisPass) {
                lastWechatKey = ""
                lastWechatAt = 0L
            }
            if (!alipayMatchedThisPass) {
                lastAlipayKey = ""
                lastAlipayAt = 0L
            }
        } catch (error: RuntimeException) {
            Log.w("PaymentCapture", "页面识别未完成", error)
        } finally {
            for (node in candidates) {
                try {
                    node.recycle()
                } catch (_: RuntimeException) {
                }
            }
        }
    }

    open fun extractText(root: AccessibilityNodeInfo, visibleOnly: Boolean): String {
        val text = StringBuilder()
        visited = 0
        collect(root, text, 0, visibleOnly)
        return text.toString()
    }

    open fun handleCapturedText(packageName: String, windowId: Int, pageText: String): Boolean {
        if (WECHAT == packageName) {
            val r = WechatPaymentParser.parse(pageText)
            Log.d("PaymentCapture", "wechat window=$windowId len=${pageText.length} parsed=${r != null}")
            if (r != null) {
                wechatMatchedThisPass = true
                val merchant = if (r.merchant.isEmpty()) AutoCategory.merchant("微信", pageText) else r.merchant
                val now = System.currentTimeMillis()
                val wechatKey = "${r.amount}|${r.direction}|${r.status}|$merchant|${r.orderNumber}|${if (r.explicitTime) r.transactionTime else 0L}"
                if (wechatKey == lastWechatKey && now - lastWechatAt < 120000L) return false
                val suggestion = AutoCategory.suggest(r.direction, r.status, merchant, pageText)
                val enriched = WechatPaymentParser.Result(
                    r.amount, r.direction, r.status, merchant, r.paymentMethod,
                    r.orderNumber, r.transactionTime, r.explicitTime
                )
                val db = Ledger(this)
                try {
                    val id = db.wechatCandidate(enriched, suggestion)
                    lastWechatKey = wechatKey
                    lastWechatAt = now
                    Log.d("PaymentCapture", "wechat candidate id=$id")
                    if (id != null && AutoSettings.enabled(this, "popup")) CandidatePopup.show(this, true, id)
                    return id != null
                } finally {
                    db.close()
                }
            } else if (pageText.contains("¥") || pageText.contains("￥") || pageText.contains("账单") ||
                pageText.contains("支付") || pageText.contains("转账") || pageText.contains("收款")
            ) {
                Log.d("PaymentCapture", "wechat miss window=$windowId len=${pageText.length}")
            }
            return false
        }
        if (ALIPAY == packageName) {
            val r = AlipayPageParser.parse(pageText)
            if (r != null) {
                alipayMatchedThisPass = true
                val now = System.currentTimeMillis()
                val alipayKey = "${r.amount}|${r.direction}|${r.status}|${r.merchant}|${r.orderNumber}|${r.transactionTime}"
                if (alipayKey == lastAlipayKey && now - lastAlipayAt < 120000L) return false
                val suggestion = AutoCategory.suggest(r.direction, r.status, r.merchant, pageText)
                val db = Ledger(this)
                try {
                    val id = db.pageCandidate(r, suggestion)
                    lastAlipayKey = alipayKey
                    lastAlipayAt = now
                    if (id != null && AutoSettings.enabled(this, "popup")) CandidatePopup.show(this, true, id)
                    return id != null
                } finally {
                    db.close()
                }
            }
            return false
        }
        val now = System.currentTimeMillis()
        val lines = ShoppingPaymentParser.lines(pageText)
        val order = ShoppingPaymentParser.order(lines)
        val merchant = ShoppingPaymentParser.merchant(lines)
        val it = prelude.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now - entry.value.at > 180000 || !supported(entry.key) || !AutoSettings.pageEnabled(this, entry.key)) {
                it.remove()
            }
        }
        var result = ShoppingPaymentParser.parseWithSource(resolveSource(packageName), pageText, now)
        if (result == null) {
            if (order.isNotEmpty() && merchant.isNotEmpty()) prelude[packageName] = Prelude(order, merchant, now)
            return false
        }
        val prior = prelude[packageName]
        if (result.merchant.isEmpty() && prior != null && result.order.isNotEmpty() && result.order == prior.order) {
            result = ShoppingPaymentParser.Result(
                result.amount, result.source, prior.merchant, result.order,
                result.paymentMethod, result.time, result.explicitTime
            )
        }
        val key = "$packageName|$windowId|${result.amount}|${result.order}|${result.merchant}|${if (result.explicitTime) result.time else 0}"
        if (key == lastKey && now - lastAt < 120000) return false
        val suggestMerchant = result.merchant.ifEmpty { result.source }
        val suggestion = AutoCategory.suggest("expenses", "支付成功", suggestMerchant, pageText)
        val db = Ledger(this)
        try {
            val id = db.shoppingCandidate(result, suggestion)
            lastKey = key
            lastAt = now
            if (id != null && AutoSettings.enabled(this, "popup")) CandidatePopup.show(this, true, id)
            return id != null
        } finally {
            db.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun collect(n: AccessibilityNodeInfo, out: StringBuilder, depth: Int, visibleOnly: Boolean) {
        if (++visited > 3000 || depth > 60 || out.length > 12000 || n.isPassword || n.isEditable) return
        if (visibleOnly && !n.isVisibleToUser) return
        val t = n.text
        if (!t.isNullOrEmpty()) out.append(t).append('\n')
        val d = n.contentDescription
        if (!d.isNullOrEmpty()) out.append(d).append('\n')
        var i = 0
        while (i < n.childCount && i < 200) {
            val child = n.getChild(i)
            if (child != null) {
                try {
                    collect(child, out, depth + 1, visibleOnly)
                } finally {
                    child.recycle()
                }
            }
            i++
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(inspect)
        scheduled = false
    }

    override fun onDestroy() {
        handler.removeCallbacks(inspect)
        scheduled = false
        clearActivePageDedup()
        prelude.clear()
        if (customPkgsPrefs != null && listenerRegistered) {
            customPkgsPrefs?.unregisterOnSharedPreferenceChangeListener(rulesListener)
            listenerRegistered = false
        }
        ruleCache.clear()
        lastRulesJson = null
        rulesDirty = true
        CandidatePopup.dismissOwned(this)
        super.onDestroy()
    }

    companion object {
        private const val WECHAT = "com.tencent.mm"
        private const val ALIPAY = "com.eg.android.AlipayGphone"
        private const val PREF_CUSTOM_PKGS = "auto_custom_pkgs"
        private const val KEY_PKG_RULES = "rules_json"
        private const val RULES_REFRESH_THROTTLE_MS = 2000L
    }
}
