package com.forest.android.assistant.core.market

import android.content.Context

/** 应用更新与脚本市场使用的数据源偏好；默认自动匹配以兼容原有双源兜底。 */
internal enum class DownloadSourcePreference(val label: String, val description: String) {
    AUTO("自动", "GitHub 与 CNB 自动选择可用源"),
    GITHUB("GitHub", "仅使用 GitHub 数据源"),
    CNB("CNB", "仅使用 CNB 数据源");

    val marketSource: MarketDataSource?
        get() = when (this) {
            AUTO -> null
            GITHUB -> MarketDataSource.GITHUB
            CNB -> MarketDataSource.CNB
        }

    companion object {
        fun fromStored(value: String?): DownloadSourcePreference =
            entries.firstOrNull { it.name == value } ?: AUTO
    }
}

/** 数据源设置的持久化与派生数据源列表。 */
internal object DownloadSourceSettings {
    private const val PREFS = "download_source"
    private const val KEY_PREFERENCE = "preference"

    fun selected(context: Context): DownloadSourcePreference {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PREFERENCE, null)
        return DownloadSourcePreference.fromStored(value)
    }

    fun setSelected(context: Context, preference: DownloadSourcePreference) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PREFERENCE, preference.name).apply()
    }

    /** 返回当前设置下允许使用的市场数据源；指定单一来源时不再并入另一镜像。 */
    fun marketSources(context: Context): List<MarketDataSource> {
        val single = selected(context).marketSource
        return if (single != null) listOf(single) else MarketDataSource.entries.toList()
    }
}
