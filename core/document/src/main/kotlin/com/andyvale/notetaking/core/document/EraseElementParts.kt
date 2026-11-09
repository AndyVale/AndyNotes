package com.andyvale.notetaking.core.document

internal fun NoteDocument.eraseElementParts(command:DocumentCommand.EraseElementParts,updatedAt:Long):CommandResult {
    val page=pages.firstOrNull { it.id==command.pageId } ?: return CommandResult.Rejected("The page no longer exists.")
    val originals=page.layers.flatMap { it.elements }.associateBy { it.id }
    if(command.replacements.isEmpty() || command.expected.keys!=command.replacements.keys ||
        command.expected.any { (id,source) -> source.id!=id || originals[id]!=source } || updatedAt<createdAtEpochMillis)
        return CommandResult.Rejected("The erased objects have changed. Try the eraser again.")
    try {
        val ids=pages.flatMap { it.layers }.flatMap { it.elements }.mapTo(hashSetOf()) { it.id }
        command.replacements.forEach { (id,pieces) ->
            val source=command.expected.getValue(id)
            require(source is DocumentElement.InkStroke || source is DocumentElement.NativeStroke)
            pieces.forEach { piece ->
                require(source::class==piece::class && ids.add(piece.id))
                piece.requireValidElement()
                if(source is DocumentElement.InkStroke && piece is DocumentElement.InkStroke)require(source.captureOrder==piece.captureOrder)
                if(source is DocumentElement.NativeStroke && piece is DocumentElement.NativeStroke) {
                    require(piece.pattern.style==source.pattern.style && piece.pattern.markPoints==source.pattern.markPoints && piece.pattern.gapPoints==source.pattern.gapPoints)
                    require(piece.colorArgb==source.colorArgb && piece.baseWidth==source.baseWidth && piece.highlighter==source.highlighter)
                    require(piece.sourceInk?.copy(id=source.sourceInk?.id ?: piece.sourceInk.id)==source.sourceInk)
                }
            }
        }
    } catch(_:IllegalArgumentException) { return CommandResult.Rejected("Invalid eraser fragments.") }
    val changed=page.copy(layers=page.layers.map { layer -> layer.copy(elements=layer.elements.flatMap { source ->
        command.replacements[source.id] ?: listOf(source)
    }) })
    return CommandResult.Applied(copy(revision=revision+1,updatedAtEpochMillis=updatedAt,pages=pages.map { if(it.id==changed.id)changed else it }))
}
