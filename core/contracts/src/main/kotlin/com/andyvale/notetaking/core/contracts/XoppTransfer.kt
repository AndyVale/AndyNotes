package com.andyvale.notetaking.core.contracts

import java.io.Closeable

/** Explicit user-selected provider destinations. Standalone tokens must name a newly created document. */
sealed interface XoppDestination {
    data class Directory(val token:String):XoppDestination
    data class Standalone(val token:String,val metadataOmissionConfirmed:Boolean):XoppDestination
}
data class XoppProgress(val message:String,val fraction:Float?=null,val canCancel:Boolean=true)
sealed interface XoppExportOutcome {
    data class Exported(val files:Int):XoppExportOutcome
    data class Failed(val message:String):XoppExportOutcome
}
/** Cancellation remains cancellation while exposing destination cleanup failures to the caller. */
class XoppExportCancellation(val incompleteFilesRemain:Boolean):java.util.concurrent.CancellationException()

/** A privately staged immutable durable revision; close releases all staged bytes. */
interface PreparedXoppExport:Closeable {
    val title:String
    val revision:Long
    val supportsStandalone:Boolean
    suspend fun publish(destination:XoppDestination,progress:(XoppProgress)->Unit):XoppExportOutcome
}
interface XoppTransfer {
    /** Unsupported content fails here, before the destination picker and any external writes. */
    suspend fun prepare(documentId:String,progress:(XoppProgress)->Unit):PreparedXoppExport
}
