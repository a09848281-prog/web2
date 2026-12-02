package jp.a09848281.networkmapper

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val scanExecutor = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var scanButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultsContainer: LinearLayout

    private var lastResult: ScanResult? = null
    private var showingMap = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(246, 248, 251))
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
        }
        scroll.addView(content)
        setContentView(scroll)
        buildScreen()
    }

    private fun buildScreen() {
        content.addView(text("NETWORK MAPPER", 23f, Color.rgb(22, 42, 60), true))
        content.addView(text("Wi-Fiネットワーク探索・機器識別", 14f, Color.rgb(92, 111, 130)))
        content.addView(space(18))

        val intro = card()
        intro.addView(text("現在接続しているWi-Fiを手動で調査します。", 15f, Color.rgb(34, 54, 72), true))
        intro.addView(space(6))
        intro.addView(text("探索範囲：現在のWi-FiのIPv4サブネット", 13f, Color.rgb(88, 106, 124)))
        intro.addView(text("対象：主要TCPポート / mDNS / SSDP・UPnP", 13f, Color.rgb(88, 106, 124)))
        intro.addView(text("自動スキャンやバックグラウンド監視は行いません。", 12f, Color.rgb(103, 119, 135)))
        content.addView(intro, matchWrap())

        content.addView(space(14))
        scanButton = Button(this).apply {
            text = "🔍  Wi-Fi探索を開始"
            textSize = 16f
            isAllCaps = false
            setOnClickListener { startScan() }
        }
        content.addView(scanButton, matchWrap())

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        content.addView(
            progressBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                topMargin = dp(12)
            }
        )
        statusText = text("探索はまだ実行されていません。", 13f, Color.rgb(92, 111, 130))
        statusText.setPadding(dp(2), dp(8), dp(2), dp(8))
        content.addView(statusText)

        resultsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(resultsContainer, matchWrap())
        renderEmptyState()
    }

    private fun startScan() {
        if (!scanButton.isEnabled) return
        scanButton.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        statusText.text = "Wi-Fi情報を確認しています..."
        val scanner = NetworkScanner(applicationContext)

        scanExecutor.execute {
            try {
                val result = scanner.scan { progress ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            progressBar.progress = progress.percent
                            statusText.text = progress.message
                        }
                    }
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        lastResult = result
                        scanButton.isEnabled = true
                        progressBar.visibility = View.GONE
                        statusText.text = "探索完了：" + result.devices.size +
                            "台を検出 / " + (result.durationMillis / 1000.0) + "秒"
                        renderResults()
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        scanButton.isEnabled = true
                        progressBar.visibility = View.GONE
                        statusText.text =
                            "探索できませんでした：" + (error.message ?: "不明なエラー")
                    }
                }
            }
        }
    }

    private fun renderEmptyState() {
        resultsContainer.removeAllViews()
        val empty = card()
        empty.addView(text("探索結果はここに表示されます。", 14f, Color.rgb(89, 108, 126)))
        empty.addView(space(6))
        empty.addView(text("探索はボタンを押したときだけ実行されます。", 12f, Color.rgb(111, 126, 141)))
        resultsContainer.addView(empty, matchWrap())
    }

    private fun renderResults() {
        val result = lastResult ?: return
        resultsContainer.removeAllViews()

        val summary = card()
        summary.addView(text("ネットワーク概要", 16f, Color.rgb(27, 47, 65), true))
        summary.addView(space(8))
        summary.addView(text("ローカルIP：" + result.localIp, 14f, Color.rgb(54, 75, 94)))
        summary.addView(text("サブネット：" + result.subnet, 14f, Color.rgb(54, 75, 94)))
        summary.addView(text("ゲートウェイ：" + result.gateway, 14f, Color.rgb(54, 75, 94)))
        summary.addView(text("探索アドレス数：" + result.scannedAddressCount, 14f, Color.rgb(54, 75, 94)))
        summary.addView(text("検出機器数：" + result.devices.size, 14f, Color.rgb(54, 75, 94), true))
        if (result.truncated) {
            summary.addView(space(6))
            summary.addView(
                text(
                    "⚠️ このサブネットは広いため、負荷を抑えて先頭" +
                        result.scannedAddressCount + "アドレスまで探索しました。",
                    12f,
                    Color.rgb(160, 92, 20)
                )
            )
        }
        resultsContainer.addView(summary, matchWrap())

        resultsContainer.addView(space(14))
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val mapButton = Button(this).apply {
            text = "🗺 マップ"
            isAllCaps = false
            setOnClickListener {
                showingMap = true
                renderResults()
            }
        }
        val listButton = Button(this).apply {
            text = "☷ 機器一覧"
            isAllCaps = false
            setOnClickListener {
                showingMap = false
                renderResults()
            }
        }
        tabs.addView(mapButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        tabs.addView(listButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        resultsContainer.addView(tabs, matchWrap())

        if (showingMap) {
            val mapCard = card()
            mapCard.addView(text("ネットワークトポロジー（推定）", 15f, Color.rgb(27, 47, 65), true))
            mapCard.addView(space(8))
            val mapView = NetworkMapView(this).apply {
                submit(result.gateway, result.devices)
            }
            mapCard.addView(mapView, matchWrap())
            mapCard.addView(space(8))
            mapCard.addView(
                text(
                    "表示線はルーターを基点にした概略図です。端末間の物理配線・スイッチ内部の実接続まではAndroidから特定できません。",
                    11f,
                    Color.rgb(105, 121, 137)
                )
            )
            resultsContainer.addView(mapCard, matchWrap())
        } else {
            result.devices.forEach { device ->
                val item = card().apply {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { showDeviceDetails(device) }
                }
                val title = if (device.isGateway) {
                    "ROUTER  " + device.deviceType
                } else {
                    "●  " + device.displayName
                }
                item.addView(text(title, 15f, Color.rgb(27, 47, 65), true))
                item.addView(
                    text(
                        device.ipAddress + "  •  " + device.deviceType,
                        12f,
                        Color.rgb(84, 103, 121)
                    )
                )
                item.addView(
                    text(
                        "メーカー：" + device.manufacturer + " / 機種：" + device.model,
                        12f,
                        Color.rgb(84, 103, 121)
                    )
                )
                item.addView(
                    text("開放確認ポート：" + device.openPorts.size, 12f, Color.rgb(84, 103, 121))
                )
                resultsContainer.addView(item, matchWrap().apply { bottomMargin = dp(9) })
            }
        }

        resultsContainer.addView(space(12))
        resultsContainer.addView(text("機器をタップすると詳細情報を確認できます。", 12f, Color.rgb(105, 121, 137)))
        resultsContainer.addView(
            text(
                "検出できない端末や、機種名を公開しない端末もあります。未検出＝未接続とは限りません。",
                11f,
                Color.rgb(105, 121, 137)
            )
        )
    }

    private fun showDeviceDetails(device: NetworkDevice) {
        val details = buildString {
            appendLine(device.displayName)
            appendLine("種類：" + device.deviceType)
            appendLine("メーカー：" + device.manufacturer)
            appendLine("機種：" + device.model)
            appendLine("OS：" + device.operatingSystem)
            appendLine("IP：" + device.ipAddress)
            appendLine("MAC：" + device.macAddress)
            appendLine("開放確認ポート：" + device.openPorts.joinToString().ifBlank { "なし / 応答なし" })
            appendLine("サービス：" + device.services.joinToString().ifBlank { "検出なし" })
            appendLine("発見方法：" + device.discoveryMethods.joinToString().ifBlank { "なし" })
            appendLine("識別精度：" + device.confidence)
        }
        AlertDialog.Builder(this)
            .setTitle("機器の詳細")
            .setMessage(details)
            .setPositiveButton("閉じる", null)
            .show()
    }

    private fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), Color.rgb(224, 231, 238))
            }
        }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(2), 0, dp(2))
        }
    }

    private fun space(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        scanExecutor.shutdownNow()
        super.onDestroy()
    }
}
