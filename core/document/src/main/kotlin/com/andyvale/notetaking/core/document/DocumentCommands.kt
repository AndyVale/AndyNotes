package com.andyvale.notetaking.core.document

sealed interface DocumentCommand {
    val commandId: String

    data class RecognizeStroke(override val commandId:String,val pageId:String,
        val expected:DocumentElement,val replacement:DocumentElement.NativeStroke):DocumentCommand

    /** Explicit semantic conversion, retaining the original visual position and one Undo step. */
    data class ConvertFormula(override val commandId:String,val pageId:String,
        val expected:DocumentElement.NativeGraphic,val replacement:DocumentElement.TextElement?):DocumentCommand

    /** Ordered in-place fragment replacement across native and observed strokes. */
    data class EraseElementParts(
        override val commandId:String,
        val pageId:String,
        val expected:Map<String,DocumentElement>,
        val replacements:Map<String,List<DocumentElement>>,
    ):DocumentCommand

    /** Transfers identities atomically; expected pages reject stale geometry or destinations. */
    data class MoveElementsToPage(
        override val commandId: String,
        val sourcePage: NotePage,
        val destinationPage: NotePage,
        val expected: Map<String, DocumentElement>,
        val dxPoints: Float,
        val dyPoints: Float,
        val prepared: PreparedElementTranslation? = null,
    ) : DocumentCommand

    /** One ordered atomic edit across object types. Replacements retain identity and visual position. */
    data class EditElements(
        override val commandId: String,
        val pageId: String,
        val expected: Map<String, DocumentElement>,
        val replacements: Map<String, DocumentElement?>,
        val insertions: Map<String, List<DocumentElement>> = emptyMap(),
    ) : DocumentCommand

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

    /** Replaces cut strokes in place, retaining layer and visual stacking order. */
    data class EraseStrokeParts(
        override val commandId: String,
        val pageId: String,
        val replacements: Map<String, List<DocumentElement.InkStroke>>,
    ) : DocumentCommand

    /** Atomic whole-stroke edit. Expected sources prevent delayed input from overwriting Undo. */
    data class EditStrokes(
        override val commandId: String,
        val pageId: String,
        val expected: Map<String, DocumentElement.InkStroke>,
        /** Null deletes; a replacement retains its source identity and stacking position. */
        val replacements: Map<String, DocumentElement.InkStroke?>,
        /** Copies append within existing destination layers in the supplied visual order. */
        val insertions: Map<String, List<DocumentElement.InkStroke>> = emptyMap(),
    ) : DocumentCommand

    data class AddPage(
        override val commandId: String,
        val afterPageId: String,
        val page: NotePage,
    ) : DocumentCommand

    data class DeletePage(
        override val commandId: String,
        val pageId: String,
    ) : DocumentCommand

    data class ChangePageBackground(
        override val commandId: String,
        val pageId: String,
        val background: PageBackground,
    ) : DocumentCommand

    data class ChangePaperSettings(
        override val commandId: String,
        val pageId: String,
        val settings: PaperSettings,
        val target: PaperSettingsTarget,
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
): CommandResult = applyIndexed(command,updatedAtEpochMillis,null)

internal fun NoteDocument.applyIndexed(
    command:DocumentCommand, updatedAtEpochMillis:Long, index:DocumentEditIndex?,
):CommandResult {
    // Standalone batch commands also need at most one document traversal.
    val existing by lazy(LazyThreadSafetyMode.NONE) {
        buildSet { pages.forEach { page -> page.layers.forEach { layer -> layer.elements.forEach { add(it.id) } } } }
    }
    fun contains(id:String)=index?.contains(id) ?: (id in existing)
    if (command.commandId.isBlank()) {
        return CommandResult.Rejected("Command identity must not be blank.")
    }

    if (command is DocumentCommand.RecognizeStroke) return recognizeStroke(command,updatedAtEpochMillis)

    if (command is DocumentCommand.MoveElementsToPage) return moveElementsToPage(command, updatedAtEpochMillis, index)
    if(command is DocumentCommand.ConvertFormula)return convertFormula(command,updatedAtEpochMillis)

    if(command is DocumentCommand.EraseElementParts)return eraseElementParts(command,updatedAtEpochMillis,::contains)

    if (command is DocumentCommand.EditElements) {
        val page = pages.firstOrNull { it.id == command.pageId }
            ?: return CommandResult.Rejected("The page no longer exists.")
        val originals = if(command.expected.isEmpty()) emptyMap() else page.layers.flatMap { it.elements }.associateBy { it.id }
        if (!command.expected.keys.containsAll(command.replacements.keys) ||
            command.expected.any { (id, source) -> id != source.id || originals[id] != source })
            return CommandResult.Rejected("The selected objects have changed. Select them again.")
        if (command.insertions.keys.any { id -> page.layers.none { it.id == id } })
            return CommandResult.Rejected("The destination layer no longer exists.")
        if (updatedAtEpochMillis < createdAtEpochMillis) return CommandResult.Rejected("Invalid edit time.")
        try {
            val identities = hashSetOf<String>()
            val lastOrder = index?.lastOrder(page.id) ?: page.layers.flatMap { it.elements }.mapNotNull { it.captureOrderOrNull }.maxOrNull() ?: -1L
            val orders = hashSetOf<Long>()
            command.insertions.values.flatten().forEach { element ->
                element.requireValidElement()
                require(!contains(element.id) && identities.add(element.id)) { "Copies require new identities." }
                element.captureOrderOrNull?.let { order ->
                    require(order > lastOrder && orders.add(order)) { "Copies require new capture order." }
                }
            }
            command.replacements.forEach { (id, element) -> element?.let {
                require(it.id == id); it.requireValidElement()
                val source = originals.getValue(id)
                require(source::class == it::class) { "An edit cannot change object type." }
                require(source.captureOrderOrNull == it.captureOrderOrNull)
            } }
        } catch (failure: IllegalArgumentException) {
            return CommandResult.Rejected(failure.message ?: "Invalid object edit.")
        }
        if (command.insertions.values.all { it.isEmpty() } && command.replacements.all { (id, value) -> originals[id] == value })
            return CommandResult.Rejected("The objects are unchanged.")
        val layers = page.layers.map { layer ->
            if(command.replacements.isEmpty()) {
                val additions=command.insertions[layer.id].orEmpty()
                if(additions.isEmpty()) layer else layer.copy(elements=layer.elements+additions)
            } else layer.copy(elements = layer.elements.mapNotNull { element ->
                if (element.id in command.replacements) command.replacements[element.id] else element
            } + command.insertions[layer.id].orEmpty())
        }
        return CommandResult.Applied(copy(revision = revision + 1, updatedAtEpochMillis = updatedAtEpochMillis,
            pages = pages.map { if (it.id == page.id) it.copy(layers = layers) else it }))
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

    if (command is DocumentCommand.ChangePaperSettings) {
        try { command.settings.requireValid() } catch (failure: IllegalArgumentException) {
            return CommandResult.Rejected(failure.message ?: "Invalid paper settings.")
        }
        if (command.target == PaperSettingsTarget.FUTURE_PAGES) {
            if (newPagePreset == command.settings) return CommandResult.Rejected("Future pages already use these settings.")
            return CommandResult.Applied(copy(newPagePreset = command.settings, revision = revision + 1,
                updatedAtEpochMillis = updatedAtEpochMillis).requireValid())
        }
        if (command.target == PaperSettingsTarget.CURRENT_PAGE && pages.none { it.id == command.pageId }) {
            return CommandResult.Rejected("The page no longer exists.")
        }
        if (command.target == PaperSettingsTarget.CURRENT_PAGE && pages.any { it.id == command.pageId && it.background is PageBackground.Pdf })
            return CommandResult.Rejected("Imported PDF pages have fixed backgrounds and dimensions.")
        val settings = command.settings
        val updated = pages.map { page ->
            if (page.background !is PageBackground.Pdf && (command.target == PaperSettingsTarget.ALL_PAGES || page.id == command.pageId))
                page.copy(widthPoints = settings.widthPoints, heightPoints = settings.heightPoints, background = settings.background)
            else page
        }
        val preset = if (command.target == PaperSettingsTarget.ALL_PAGES) settings else newPagePreset
        if (updated == pages && preset == newPagePreset) return CommandResult.Rejected("The pages already use these settings.")
        return updatedDocument(updatedAtEpochMillis, updated, preset)
    }

    if (command is DocumentCommand.AddPage) {
        val pageIndex = pages.indexOfFirst { it.id == command.afterPageId }
        if (pageIndex < 0) return CommandResult.Rejected("The current page no longer exists.")
        val updatedPages = pages.toMutableList().apply { add(pageIndex + 1, command.page) }
        return updatedDocument(updatedAtEpochMillis, updatedPages)
    }

    if (command is DocumentCommand.DeletePage) {
        if (pages.size == 1) {
            return CommandResult.Rejected("A note must keep at least one page.")
        }
        if (pages.none { it.id == command.pageId }) {
            return CommandResult.Rejected("The page no longer exists.")
        }
        return updatedDocument(
            updatedAtEpochMillis,
            pages.filterNot { it.id == command.pageId },
        )
    }

    if (command is DocumentCommand.ChangePageBackground) {
        if (command.background is PageBackground.Pdf || pages.any { it.id == command.pageId && it.background is PageBackground.Pdf })
            return CommandResult.Rejected("Imported PDF backgrounds are immutable.")
        val pageIndex = pages.indexOfFirst { it.id == command.pageId }
        if (pageIndex < 0) return CommandResult.Rejected("The page no longer exists.")
        if (pages[pageIndex].background == command.background) {
            return CommandResult.Rejected("The page already uses that background.")
        }
        val updatedPages = pages.toMutableList().apply {
            this[pageIndex] = this[pageIndex].copy(background = command.background)
        }
        return updatedDocument(updatedAtEpochMillis, updatedPages)
    }

    if (command is DocumentCommand.EditStrokes) {
        val page = pages.firstOrNull { it.id == command.pageId }
            ?: return CommandResult.Rejected("The page no longer exists.")
        val originals = page.layers.flatMap { it.elements }.associateBy { it.id }
        if ((command.replacements.isEmpty() && command.insertions.values.all { it.isEmpty() }) ||
            !command.expected.keys.containsAll(command.replacements.keys) ||
            command.expected.any { (id, source) -> id != source.id || originals[id] != source }) {
            return CommandResult.Rejected("The selected strokes have changed. Select them again.")
        }
        if (updatedAtEpochMillis < createdAtEpochMillis) return CommandResult.Rejected("Invalid edit time.")
        if (command.insertions.keys.any { id -> page.layers.none { it.id == id } })
            return CommandResult.Rejected("The destination layer no longer exists.")
        try {
            val existingIds = hashSetOf<String>()
            val captureOrders = hashSetOf<Long>()
            val lastCaptureOrder=index?.lastInkOrder(page.id) ?: page.layers.asSequence()
                .flatMap { it.elements.asSequence() }.filterIsInstance<DocumentElement.InkStroke>()
                .maxOfOrNull { it.captureOrder } ?: -1L
            command.insertions.values.flatten().forEach { stroke ->
                stroke.requireValid()
                require(!contains(stroke.id) && existingIds.add(stroke.id)) { "Inserted strokes require new unique identities." }
                require(stroke.captureOrder>lastCaptureOrder && captureOrders.add(stroke.captureOrder)) { "Inserted strokes require new capture order." }
            }
            command.replacements.forEach { (id, replacement) -> replacement?.let {
                require(it.id == id && it.captureOrder == command.expected.getValue(id).captureOrder) {
                    "Edits must retain stroke identity and capture order."
                }
                it.requireValid()
            } }
        } catch (failure: IllegalArgumentException) {
            return CommandResult.Rejected(failure.message ?: "Invalid stroke edit.")
        }
        if (command.insertions.values.all { it.isEmpty() } && command.replacements.all { (id, value) -> value == originals[id] })
            return CommandResult.Rejected("The selected strokes are unchanged.")
        val layers = page.layers.map { layer -> layer.copy(elements = layer.elements.mapNotNull { element ->
            if (command.replacements.containsKey(element.id)) command.replacements[element.id] else element
        } + command.insertions[layer.id].orEmpty()) }
        return CommandResult.Applied(copy(revision = revision + 1, updatedAtEpochMillis = updatedAtEpochMillis,
            pages = pages.map { if (it.id == page.id) it.copy(layers = layers) else it }))
    }

    if (command is DocumentCommand.EraseStrokeParts) {
        val page = pages.firstOrNull { it.id == command.pageId }
            ?: return CommandResult.Rejected("The page no longer exists.")
        val originals = page.layers.flatMap { it.elements }.associateBy { it.id }
        if (command.replacements.isEmpty() || command.replacements.keys.any { it !in originals }) {
            return CommandResult.Rejected("The cut strokes no longer exist.")
        }
        if (command.replacements.any { (id, pieces) ->
                val original = originals[id] as? DocumentElement.InkStroke
                original == null || pieces.any { it.brush != original.brush || it.captureOrder != original.captureOrder }
            }) return CommandResult.Rejected("Cut pieces must retain their source brush and capture order.")
        if (updatedAtEpochMillis < createdAtEpochMillis) return CommandResult.Rejected("Invalid edit time.")
        val existingIds = hashSetOf<String>()
        try {
            command.replacements.values.forEach { pieces -> pieces.forEach { piece ->
                piece.requireValid()
                require(!contains(piece.id) && existingIds.add(piece.id)) { "Cut pieces require new unique identities." }
            } }
        } catch (failure: IllegalArgumentException) {
            return CommandResult.Rejected(failure.message ?: "Invalid cut stroke.")
        }
        val layers = page.layers.map { layer ->
            layer.copy(elements = layer.elements.flatMap { element ->
                command.replacements[element.id] ?: listOf(element)
            })
        }
        // Unchanged pages/strokes were validated on entry to the session. Revalidating every
        // original input sample here would put document-size work back on the UI thread.
        return CommandResult.Applied(copy(revision = revision + 1, updatedAtEpochMillis = updatedAtEpochMillis,
            pages = pages.map { if (it.id == page.id) it.copy(layers = layers) else it }))
    }

    val pageId = when (command) {
        is DocumentCommand.ConvertFormula -> error("Handled above.")
        is DocumentCommand.EraseElementParts -> error("Handled above.")
        is DocumentCommand.AddStroke -> command.pageId
        is DocumentCommand.EraseStrokes -> command.pageId
        is DocumentCommand.AddPage,
        is DocumentCommand.DeletePage,
        is DocumentCommand.ChangePageBackground,
        is DocumentCommand.ChangePaperSettings,
        is DocumentCommand.RenameDocument,
        is DocumentCommand.EraseStrokeParts,
        is DocumentCommand.EditStrokes,
        is DocumentCommand.EditElements, is DocumentCommand.MoveElementsToPage -> error("Handled above.")
    }
    val layerId = when (command) {
        is DocumentCommand.ConvertFormula -> error("Handled above.")
        is DocumentCommand.EraseElementParts -> error("Handled above.")
        is DocumentCommand.AddStroke -> command.layerId
        is DocumentCommand.EraseStrokes -> command.layerId
        is DocumentCommand.AddPage,
        is DocumentCommand.DeletePage,
        is DocumentCommand.ChangePageBackground,
        is DocumentCommand.ChangePaperSettings,
        is DocumentCommand.RenameDocument,
        is DocumentCommand.EraseStrokeParts,
        is DocumentCommand.EditStrokes,
        is DocumentCommand.EditElements, is DocumentCommand.MoveElementsToPage -> error("Handled above.")
    }
    val pageIndex = pages.indexOfFirst { it.id == pageId }
    if (pageIndex < 0) return CommandResult.Rejected("The target page no longer exists.")
    val page = pages[pageIndex]
    val layerIndex = page.layers.indexOfFirst { it.id == layerId }
    if (layerIndex < 0) return CommandResult.Rejected("The target layer no longer exists.")
    val layer = page.layers[layerIndex]

    val updatedElements = when (command) {
        is DocumentCommand.ConvertFormula -> error("Handled above.")
        is DocumentCommand.EraseElementParts -> error("Handled above.")
        is DocumentCommand.RenameDocument,
        is DocumentCommand.EraseStrokeParts,
        is DocumentCommand.EditStrokes,
        is DocumentCommand.EditElements, is DocumentCommand.MoveElementsToPage -> error("Handled above.")
        is DocumentCommand.AddPage,
        is DocumentCommand.DeletePage,
        is DocumentCommand.ChangePageBackground,
        is DocumentCommand.ChangePaperSettings -> error("Handled above.")
        is DocumentCommand.AddStroke -> {
            runCatching { command.stroke.requireValid() }
                .getOrElse { return CommandResult.Rejected(it.message ?: "Invalid stroke.") }
            if (index?.contains(command.stroke.id) ?: pages.any { candidate ->
                    candidate.layers.any { layer -> layer.elements.any { it.id==command.stroke.id } }
                }) {
                return CommandResult.Rejected("The stroke was already applied.")
            }
            layer.elements + command.stroke
        }

        is DocumentCommand.EraseStrokes -> {
            if (command.strokeIds.isEmpty()) {
                return CommandResult.Rejected("No strokes intersected the eraser.")
            }
            val retained = layer.elements.filterNot { it is DocumentElement.InkStroke && it.id in command.strokeIds }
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

private fun NoteDocument.updatedDocument(
    updatedAtEpochMillis: Long,
    updatedPages: List<NotePage>,
    updatedNewPagePreset: PaperSettings? = newPagePreset,
): CommandResult = try {
    CommandResult.Applied(
        copy(
            revision = revision + 1,
            updatedAtEpochMillis = updatedAtEpochMillis,
            pages = updatedPages,
            newPagePreset = updatedNewPagePreset,
        ).requireValid(),
    )
} catch (failure: IllegalArgumentException) {
    CommandResult.Rejected(failure.message ?: "The page change is invalid.")
}
