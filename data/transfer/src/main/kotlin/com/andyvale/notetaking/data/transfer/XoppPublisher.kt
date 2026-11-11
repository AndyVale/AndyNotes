package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.andyvale.notetaking.core.contracts.*
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.*

/** All created children belong to this operation; cleanup never removes an existing user document. */
internal class XoppPublisher(context:Context) {
    private val resolver=context.applicationContext.contentResolver
    private val io=GrantedInputIo(context)
    suspend fun publish(destination:XoppDestination,files:List<File>,progress:(XoppProgress)->Unit):XoppExportOutcome {
        val ownership=OwnedOutputs()
        // CreateDocument already created this standalone document before invoking the exporter.
        if(destination is XoppDestination.Standalone) {
            require(destination.metadataOmissionConfirmed)
            val uri=Uri.parse(destination.token);require(uri.scheme=="content");ownership.register(uri)
        }
        try {
            io.run { signal,active,track ->
                val targets:List<Pair<File,Uri>> = when(destination) {
                    is XoppDestination.Directory -> {
                        val tree=Uri.parse(destination.token);require(tree.scheme=="content")
                        val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
                        val existing=HashSet<String>()
                        val children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent))
                        resolver.query(children,arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),null,null,null,signal)?.use { cursor ->
                            track(cursor);while(cursor.moveToNext()) { active();require(existing.size<10000) { "Choose a directory with fewer entries." };existing+=cursor.getString(0) }
                        } ?: error("The destination directory could not be inspected.")
                        val folder=ownership.creating {
                            val uri=requireNotNull(DocumentsContract.createDocument(resolver,parent,DocumentsContract.Document.MIME_TYPE_DIR,files.last().name.removeSuffix(".xopp"))) { "The provider could not create the project directory." }
                            require(uri.authority==tree.authority && DocumentsContract.getDocumentId(uri)!=DocumentsContract.getDocumentId(parent) && DocumentsContract.getDocumentId(uri) !in existing) { "The provider did not create a new project directory." }
                            uri
                        }
                        files.map { file ->
                            active();val mime=when(file.extension) { "pdf"->"application/pdf";"xopp"->"application/x-xopp";else->"application/json" }
                            val uri=ownership.creating { requireNotNull(DocumentsContract.createDocument(resolver,folder,mime,file.name)) { "The provider could not create an export file." } }
                            resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
                                require(cursor.moveToFirst() && cursor.getString(0)==file.name) { "The provider renamed a required dependency. The export was not published." }
                            } ?: error("The provider did not expose the created filename.")
                            file to uri
                        }
                    }
                    is XoppDestination.Standalone -> {
                        require(destination.metadataOmissionConfirmed)
                        listOf(files.last() to Uri.parse(destination.token))
                    }
                }
                targets.forEachIndexed { index,(file,uri) ->
                    active();progress(XoppProgress("Writing ${index+1} of ${targets.size} files…",index.toFloat()/targets.size))
                    val descriptor=requireNotNull(resolver.openFileDescriptor(uri,"w",signal));track(descriptor)
                    descriptor.use { pfd -> FileOutputStream(pfd.fileDescriptor).use { output ->
                        track(output);file.inputStream().use { input -> val buffer=ByteArray(65536);while(true) { active();val count=input.read(buffer);if(count<0)break;output.write(buffer,0,count) } };output.flush();if(pfd.canDetectErrors())pfd.checkError()
                    } }
                }
                active()
            }
            return XoppExportOutcome.Exported(if(destination is XoppDestination.Standalone)1 else files.size)
        } catch(cancelled:CancellationException) {
            val cleaned=cleanup(ownership)
            throw XoppExportCancellation(!cleaned).also { it.initCause(cancelled) }
        } catch(_:Exception) {
            val cleaned=cleanup(ownership)
            return XoppExportOutcome.Failed(if(cleaned)"XOPP export failed. No complete project was published." else "XOPP export failed. Some incomplete files could not be removed from the selected directory.")
        }
    }
    /** Binder createDocument has no cancellation signal. Late results still belong to this export. */
    private inner class OwnedOutputs {
        private val created=ArrayList<Uri>()
        private var closed=false
        private var inFlight=0
        fun register(uri:Uri) {
            val late=synchronized(this) { if(closed)true else { created+=uri;false } }
            if(late) {
                // This runs on the provider lane after a canceled Binder call finally returns.
                // Cleanup already reported that an in-flight creation might leave an output.
                try { DocumentsContract.deleteDocument(resolver,uri) } catch(_:Exception) { }
                throw CancellationException()
            }
        }
        fun creating(create:()->Uri):Uri {
            synchronized(this) { check(!closed);inFlight++ }
            try { return create().also(::register) }
            finally { synchronized(this) { inFlight-- } }
        }
        fun finish():Pair<List<Uri>,Boolean> = synchronized(this) {
            closed=true
            created.toList() to (inFlight==0)
        }
    }
    private suspend fun cleanup(ownership:OwnedOutputs):Boolean=withContext(NonCancellable) {
        val (created,settled)=ownership.finish()
        var complete=settled
        for(uri in created.asReversed())try { io.run { _,_,_->if(!DocumentsContract.deleteDocument(resolver,uri))complete=false } } catch(_:Exception) { complete=false }
        complete
    }
}
