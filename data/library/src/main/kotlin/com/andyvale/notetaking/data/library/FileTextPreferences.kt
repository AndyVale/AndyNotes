package com.andyvale.notetaking.data.library

import android.content.Context
import android.util.AtomicFile
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.TextContentType
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class FileTextPreferences(source:File,private val scope:CoroutineScope):TextPreferencesRepository {
    @Inject constructor(@ApplicationContext context:Context,@ApplicationScope scope:CoroutineScope):this(File(context.filesDir,"text-preferences-v1"),scope)
    private val file=AtomicFile(source)
    private val writes=Mutex()
    private val mutable=MutableStateFlow(TextPreferencesState(loading=true))
    override val state=mutable.asStateFlow()
    init { scope.launch { writes.withLock {
        try {
            val type=if(file.baseFile.exists() || File(file.baseFile.path+".bak").exists()) {
                val bytes=file.openRead().use { it.readNBytes(65) }
                require(bytes.size<=64)
                when(bytes.decodeToString()) { "1:PLAIN"->TextContentType.PLAIN;"1:MARKDOWN"->TextContentType.MARKDOWN;else->throw IOException("Invalid text preference") }
            } else TextContentType.PLAIN
            mutable.value=TextPreferencesState(type)
        } catch(cancelled:CancellationException) { throw cancelled }
        catch(_:IOException) { mutable.value=TextPreferencesState(saveFailed=true) }
        catch(_:IllegalArgumentException) { mutable.value=TextPreferencesState(saveFailed=true) }
    } } }
    override fun setType(type:TextContentType) { if(mutable.value.loading)return;mutable.update { it.copy(type=type) };persist() }
    override fun retry()=persist()
    private fun persist() { scope.launch { writes.withLock {
        val snapshot=mutable.value
        try {
            val output=file.startWrite()
            try { output.write("1:${snapshot.type.name}".encodeToByteArray());file.finishWrite(output) }
            catch(error:IOException) { file.failWrite(output);throw error }
            if(mutable.value.type==snapshot.type)mutable.update { it.copy(saveFailed=false) }
        } catch(_:IOException) { mutable.update { it.copy(saveFailed=true) } }
    } } }
}
