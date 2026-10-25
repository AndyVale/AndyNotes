package com.andyvale.notetaking.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppDestination : NavKey {
    @Serializable
    data object Library : AppDestination

    @Serializable
    data object Settings : AppDestination

    @Serializable
    data object AboutBuild : AppDestination

    @Serializable
    data class Editor(val documentId: String) : AppDestination
}
