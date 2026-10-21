package com.andyvale.notetaking.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.andyvale.notetaking.ui.AboutBuildScreen
import com.andyvale.notetaking.ui.LibraryPlaceholderScreen

@Composable
fun NoteTakingApp() {
    val backStack = rememberNavBackStack(AppDestination.Library)

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryProvider = { destination ->
            when (destination) {
                AppDestination.Library -> NavEntry(destination) {
                    LibraryPlaceholderScreen(
                        onAbout = dropUnlessResumed {
                            backStack.add(AppDestination.AboutBuild)
                        },
                    )
                }

                AppDestination.AboutBuild -> NavEntry(destination) {
                    AboutBuildScreen(onBack = { backStack.removeLastOrNull() })
                }

                else -> error("Unknown destination: $destination")
            }
        },
    )
}
