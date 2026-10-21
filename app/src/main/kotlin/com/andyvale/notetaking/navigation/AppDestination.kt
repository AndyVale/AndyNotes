package com.andyvale.notetaking.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

sealed interface AppDestination : NavKey {
    @Serializable
    data object Library : AppDestination

    @Serializable
    data object AboutBuild : AppDestination
}
