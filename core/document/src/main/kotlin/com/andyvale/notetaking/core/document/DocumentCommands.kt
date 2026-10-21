package com.andyvale.notetaking.core.document

sealed interface DocumentCommand {
    val commandId: String

    data class RenameDocument(
        override val commandId: String,
        val title: String,
    ) : DocumentCommand

    data class AddStroke(
        override val commandId: String,
        val pageId: String,
        val layerId: String,
        val stroke: DocumentElement.InkStroke,
    ) : DocumentCommand

    data class EraseStrokes(
        override val commandId: String,
        val pageId: String,
        val layerId: String,
        val strokeIds: Set<String>,
    ) : DocumentCommand
}

sealed interface CommandResult {
    data class Applied(val document: NoteDocument) : CommandResult
    data class Rejected(val reason: String) : CommandResult
}

/** Applies one completed edit atomically and advances the visible revision exactly once. */
fun NoteDocument.applyCommand(
    command: DocumentCommand,
    updatedAtEpochMillis: Long,
): CommandResult {
    if (command.commandId.isBlank()) {
        return CommandResult.Rejected("Command identity must not be blank.")
    }

    if (command is DocumentCommand.RenameDocument) {
        val title = normalizeLibraryName(command.title)
            ?: return CommandResult.Rejected(
                "The note title must contain 1 to $MAX_LIBRARY_NAME_LENGTH visible characters.",
            )
        if (title == this.title) {
            return CommandResult.Rejected("The note already has that title.")
        }
        return CommandResult.Applied(
            copy(
                title = title,
                revision = revision + 1,
                updatedAtEpochMillis = updatedAtEpochMillis,
            ),
        )
    }

    val pageId = when (command) {
        is DocumentCommand.AddStroke -> command.pageId
        is DocumentCommand.EraseStrokes -> command.pageId
        is DocumentCommand.RenameDocument -> error("Handled above.")
    }
    val layerId = when (command) {
        is DocumentCommand.AddStroke -> command.layerId
        is DocumentCommand.EraseStrokes -> command.layerId
        is DocumentCommand.RenameDocument -> error("Handled above.")
    }
    val pageIndex = pages.indexOfFirst { it.id == pageId }
    if (pageIndex < 0) return CommandResult.Rejected("The target page no longer exists.")
    val page = pages[pageIndex]
    val layerIndex = page.layers.indexOfFirst { it.id == layerId }
    if (layerIndex < 0) return CommandResult.Rejected("The target layer no longer exists.")
    val layer = page.layers[layerIndex]

    val updatedElements = when (command) {
        is DocumentCommand.RenameDocument -> error("Handled above.")
        is DocumentCommand.AddStroke -> {
            runCatching { command.stroke.requireValid() }
                .getOrElse { return CommandResult.Rejected(it.message ?: "Invalid stroke.") }
            if (pages.any { candidate ->
                    candidate.layers.any { candidateLayer ->
                        candidateLayer.elements.any { it.id == command.stroke.id }
                    }
                }
            ) {
                return CommandResult.Rejected("The stroke was already applied.")
            }
            layer.elements + command.stroke
        }

        is DocumentCommand.EraseStrokes -> {
            if (command.strokeIds.isEmpty()) {
                return CommandResult.Rejected("No strokes intersected the eraser.")
            }
            val retained = layer.elements.filterNot { it.id in command.strokeIds }
            if (retained.size == layer.elements.size) {
                return CommandResult.Rejected("The selected strokes no longer exist.")
            }
            retained
        }
    }

    val updatedLayers = page.layers.toMutableList().apply {
        this[layerIndex] = layer.copy(elements = updatedElements)
    }
    val updatedPages = pages.toMutableList().apply {
        this[pageIndex] = page.copy(layers = updatedLayers)
    }
    return CommandResult.Applied(
        copy(
            revision = revision + 1,
            updatedAtEpochMillis = updatedAtEpochMillis,
            pages = updatedPages,
        ),
    )
}
