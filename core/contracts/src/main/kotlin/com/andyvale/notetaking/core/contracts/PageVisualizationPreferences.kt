package com.andyvale.notetaking.core.contracts

import kotlinx.coroutines.flow.StateFlow

enum class PageVisualizationMode { SINGLE_PAGE, SCROLL_PAGES }

data class PageVisualizationState(
    val mode: PageVisualizationMode = PageVisualizationMode.SINGLE_PAGE,
    val isLoading: Boolean = false,
    val saveFailed: Boolean = false,
)

/** Device-wide viewing preference. Changes never create document revisions. */
interface PageVisualizationPreferences {
    val state: StateFlow<PageVisualizationState>
    fun select(mode: PageVisualizationMode)
    fun retrySave()
}
