package com.andyvale.notetaking.core.document

/** Session-owned index of materialized pages. Mutate under the session lock, after acceptance. */
class DocumentEditIndex(initial:NoteDocument) {
    private val ids=HashSet<String>()
    private val last=HashMap<String,Long>()
    // EditStrokes uses only pressure ink for its capture ordering rule.
    private val lastInk=HashMap<String,Long>()
    private val pages=HashMap<String,NotePage>()
    private var current=initial

    init { initial.pages.forEach(::register) }

    private fun add(pageId:String,element:DocumentElement) {
        ids.add(element.id)
        if(element is DocumentElement.InkStroke)lastInk[pageId]=maxOf(lastInkOrder(pageId),element.captureOrder)
        element.captureOrderOrNull?.let { last[pageId]=maxOf(lastOrder(pageId),it) }
    }

    private fun register(page:NotePage) {
        pages[page.id]=page
        page.layers.forEach { layer -> layer.elements.forEach { add(page.id,it) } }
    }

    internal fun contains(id:String)=id in ids
    internal fun lastInkOrder(pageId:String)=lastInk[pageId] ?: -1L
    internal fun lastOrder(pageId:String)=last[pageId] ?: -1L
    fun nextCaptureOrder(pageId:String):Long? =
        lastOrder(pageId).takeIf { it<Long.MAX_VALUE && pages[pageId]?.pendingContent==false }?.plus(1)

    fun apply(command:DocumentCommand,time:Long):CommandResult =
        current.applyIndexed(command,time,this)

    /** Commands never change existing elements on the two append paths. All other
     * transitions, including history traversal and page verification, reconcile
     * only changed pages. Remove both sides of transfers before re-registering. */
    fun accept(next:NoteDocument,command:DocumentCommand?=null) {
        when {
            command is DocumentCommand.AddStroke -> {
                add(command.pageId,command.stroke)
                pages[command.pageId]=next.pages.first { it.id==command.pageId }
            }
            command is DocumentCommand.EditElements && command.replacements.isEmpty() -> {
                command.insertions.values.forEach { elements -> elements.forEach { add(command.pageId,it) } }
                pages[command.pageId]=next.pages.first { it.id==command.pageId }
            }
            else -> {
                val changed=next.pages.filter { pages[it.id]!==it }
                val retained=if(next.pages.size<pages.size || changed.any { it.id !in pages })next.pages.mapTo(hashSetOf()) { it.id } else null
                fun remove(id:String) {
                    pages.remove(id)?.layers?.forEach { layer -> layer.elements.forEach { ids.remove(it.id) } }
                    last.remove(id)
                    lastInk.remove(id)
                }
                if(retained!=null)(pages.keys-retained).forEach(::remove)
                changed.forEach { remove(it.id) }
                changed.forEach(::register)
            }
        }
        current=next
    }
}
