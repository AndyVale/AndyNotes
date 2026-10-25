package com.andyvale.notetaking.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.andyvale.notetaking.feature.editor.EditorRoute
import com.andyvale.notetaking.feature.library.LibraryRoute
import com.andyvale.notetaking.ui.AboutBuildScreen

@Composable
fun NoteTakingApp(pdfPages:com.andyvale.notetaking.engine.pdf.PdfPageProvider?=null) {
    val backStack = rememberNavBackStack(AppDestination.Library)

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = { destination ->
            when (destination) {
                AppDestination.Library -> NavEntry(destination) {
                    LibraryRoute(
                        onOpenDocument = { documentId ->
                            backStack.add(AppDestination.Editor(documentId))
                        },
                        onSettings = dropUnlessResumed { backStack.add(AppDestination.Settings) },
                        onAbout = dropUnlessResumed {
                            backStack.add(AppDestination.AboutBuild)
                        },
                    )
                }

                AppDestination.Settings -> NavEntry(destination) {
                    com.andyvale.notetaking.feature.settings.SettingsRoute(onBack = { backStack.removeLastOrNull() })
                }
                AppDestination.AboutBuild -> NavEntry(destination) {
                    AboutBuildScreen(onBack = { backStack.removeLastOrNull() })
                }

                is AppDestination.Editor -> NavEntry(destination) {
                    EditorRoute(
                        documentId = destination.documentId,
                        pdfPages=pdfPages,
                        onBack = { backStack.removeLastOrNull() },
                    )
                }

                else -> error("Unknown destination: $destination")
            }
        },
    )
}
