package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.TextContentType
import kotlinx.coroutines.flow.StateFlow

data class TextPreferencesState(val type:TextContentType=TextContentType.PLAIN,val loading:Boolean=false,val saveFailed:Boolean=false)
/** Remembered next-field format, independent of pen colors and document revisions. */
interface TextPreferencesRepository {
    val state:StateFlow<TextPreferencesState>
    fun setType(type:TextContentType)
    fun retry()
}
