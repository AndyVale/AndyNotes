package com.andyvale.notetaking.core.document

internal fun NoteDocument.convertFormula(command:DocumentCommand.ConvertFormula,time:Long):CommandResult {
    val page=pages.firstOrNull { it.id==command.pageId } ?: return CommandResult.Rejected("The original formula page is unavailable.")
    if(command.expected.kind!=NativeGraphicKind.PDF_FORMULA || time<createdAtEpochMillis ||
        page.layers.flatMap { it.elements }.none { it.id==command.expected.id && it==command.expected })
        return CommandResult.Rejected("The original formula changed. Its conversion draft is retained.")
    try {
        command.replacement?.let { replacement ->
            replacement.requireValid()
            require(pages.flatMap { it.layers }.flatMap { it.elements }.none { it.id==replacement.id })
        }
    } catch(_:IllegalArgumentException) { return CommandResult.Rejected("Invalid formula conversion.") }
    val changed=page.copy(layers=page.layers.map { layer -> layer.copy(elements=layer.elements.mapNotNull { element ->
        if(element.id==command.expected.id)command.replacement else element
    }) })
    return CommandResult.Applied(copy(revision=revision+1,updatedAtEpochMillis=time,pages=pages.map { if(it.id==changed.id)changed else it }))
}
