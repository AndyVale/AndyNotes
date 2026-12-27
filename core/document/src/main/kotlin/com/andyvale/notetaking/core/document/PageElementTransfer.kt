package com.andyvale.notetaking.core.document

/** Translation is measured in points between source and destination page-local spaces. */
internal fun NoteDocument.moveElementsToPage(
    command: DocumentCommand.MoveElementsToPage,
    updatedAt: Long,
    index:DocumentEditIndex?,
): CommandResult {
    val source = pages.firstOrNull { it.id == command.sourcePage.id }
    val destination = pages.firstOrNull { it.id == command.destinationPage.id }
    if (source == null || destination == null || source.id == destination.id ||
        source != command.sourcePage || destination != command.destinationPage)
        return CommandResult.Rejected("The pages have changed. Move the selection again.")
    val destinationLayer = destination.layers.firstOrNull()
        ?: return CommandResult.Rejected("The destination has no editable layer.")
    val originals = source.layers.flatMap { it.elements }
    val byId=originals.associateBy { it.id }
    if (command.expected.isEmpty() || command.expected.any { (id, value) ->
            id != value.id || byId[id] != value
        }) return CommandResult.Rejected("The selected objects have changed. Select them again.")
    if (!command.dxPoints.isFinite() || !command.dyPoints.isFinite() || updatedAt < createdAtEpochMillis)
        return CommandResult.Rejected("Invalid selection movement.")
    val transferred = try {
        var order = index?.lastOrder(destination.id) ?: destination.layers.flatMap { it.elements }.mapNotNull { it.captureOrderOrNull }.maxOrNull() ?: -1L
        val prepared=command.prepared ?: PreparedElementTranslation.prepare(command.expected,command.dxPoints,command.dyPoints)
        require(prepared.expected==command.expected && prepared.dx==command.dxPoints && prepared.dy==command.dyPoints)
        originals.filter { it.id in command.expected }.map { element ->
            val moved = prepared.elements.getValue(element.id)
            if (moved is DocumentElement.InkStroke) {
                require(order < Long.MAX_VALUE)
                moved.copy(captureOrder = ++order)
            } else if(moved is DocumentElement.NativeStroke && moved.sourceInk!=null) {
                require(order<Long.MAX_VALUE)
                moved.copy(sourceInk=moved.sourceInk.copy(captureOrder=++order))
            } else moved
        }
    } catch (_: IllegalArgumentException) {
        return CommandResult.Rejected("The selection cannot be moved there.")
    }
    return CommandResult.Applied(copy(revision = revision + 1, updatedAtEpochMillis = updatedAt,
        pages = pages.map { page -> when (page.id) {
            source.id -> page.copy(layers = page.layers.map { layer ->
                layer.copy(elements = layer.elements.filterNot { it.id in command.expected })
            })
            destination.id -> page.copy(layers = page.layers.map { layer ->
                if (layer.id == destinationLayer.id) layer.copy(elements = layer.elements + transferred) else layer
            })
            else -> page
        } }))
}
