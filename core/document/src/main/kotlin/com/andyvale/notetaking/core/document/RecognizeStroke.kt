package com.andyvale.notetaking.core.document

/** The only command permitted to replace captured freehand with a different element representation. */
internal fun NoteDocument.recognizeStroke(command:DocumentCommand.RecognizeStroke,time:Long):CommandResult {
    val page=pages.firstOrNull { it.id==command.pageId } ?: return CommandResult.Rejected("The source page is gone.")
    val current=page.layers.flatMap { it.elements }.firstOrNull { it.id==command.expected.id }
    val source=when(current) {
        is DocumentElement.InkStroke -> current
        is DocumentElement.NativeStroke -> current.sourceInk.takeIf { current.recognition==null }
        else -> null
    }
    if(current!==command.expected || source==null || time<createdAtEpochMillis)return CommandResult.Rejected("The source stroke changed.")
    val replacement=command.replacement
    try {
        replacement.requireValid()
        require(replacement.id==current.id && replacement.sourceInk==source && replacement.recognition?.original==source)
        require(replacement.recognition.originalPattern==((current as? DocumentElement.NativeStroke)?.pattern ?: StrokePattern()))
    } catch(_:IllegalArgumentException) { return CommandResult.Rejected("Invalid recognized geometry.") }
    return CommandResult.Applied(copy(revision=revision+1,updatedAtEpochMillis=time,pages=pages.map {
        if(it!==page)it else it.copy(layers=it.layers.map { layer -> layer.copy(elements=layer.elements.map { element -> if(element===current)replacement else element }) })
    }))
}
