package com.andyvale.notetaking.data.library

import android.content.Context
import android.util.AtomicFile
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal class FilePenShortcutPreferences(
    source: File, private val scope: CoroutineScope,
) : PenShortcutPreferencesRepository {
    @Inject constructor(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope) :
        this(File(context.filesDir,"pen-shortcuts-v1.json"),scope)
    private val file=AtomicFile(source)
    private val writes=Mutex()
    private val mutable=MutableStateFlow(PenShortcutPreferences())
    override val state=mutable.asStateFlow()
    init { scope.launch { writes.withLock {
        try {
            val profiles=if(file.baseFile.exists() || File(file.baseFile.path+".bak").exists()) {
                val bytes=file.openRead().use { it.readNBytes(MAX_BYTES+1) };require(bytes.size<=MAX_BYTES)
                Json.decodeFromString<Record>(bytes.decodeToString()).profiles()
            } else emptyList()
            mutable.value=PenShortcutPreferences(profiles,isLoading=false)
        } catch(_:IOException) { mutable.value=PenShortcutPreferences(isLoading=false,saveFailed=true) }
          catch(_:SerializationException) { mutable.value=PenShortcutPreferences(isLoading=false,saveFailed=true) }
          catch(_:IllegalArgumentException) { mutable.value=PenShortcutPreferences(isLoading=false,saveFailed=true) }
    } } }
    override fun save(profile:PenDeviceProfile) {
        require(profile.descriptor.isNotBlank() && profile.descriptor.length<=512 && profile.name.length<=256)
        require(profile.buttons.size<=32 && profile.buttons.map { it.signal }.distinct().size==profile.buttons.size)
        require(profile.buttons.all { it.signal.isNotBlank() && it.signal.length<=64 && it.label.length<=80 })
        if(mutable.value.isLoading)return
        val profiles=mutable.value.profiles.filterNot { it.descriptor==profile.descriptor }+profile
        if(profiles.size>128)return
        mutable.value=mutable.value.copy(profiles=profiles)
        retrySave()
    }
    override fun retrySave() { scope.launch { writes.withLock {
        try {
            val bytes=Json.encodeToString(Record(devices=mutable.value.profiles.map(Device::from))).encodeToByteArray()
            require(bytes.size<=MAX_BYTES)
            val out=file.startWrite()
            try { out.write(bytes);file.finishWrite(out) } catch(error:IOException) { file.failWrite(out);throw error }
            mutable.value=mutable.value.copy(saveFailed=false)
        } catch(_:IOException) { mutable.value=mutable.value.copy(saveFailed=true) }
          catch(_:IllegalArgumentException) { mutable.value=mutable.value.copy(saveFailed=true) }
    } } }
    @Serializable private data class Record(val version:Int=1,val devices:List<Device>) {
        fun profiles():List<PenDeviceProfile> {
            require(version==1 && devices.size<=128 && devices.map { it.descriptor }.distinct().size==devices.size)
            return devices.map(Device::profile)
        }
    }
    @Serializable private data class Device(val descriptor:String,val name:String,val buttons:List<Button>) {
        fun profile():PenDeviceProfile {
            require(descriptor.isNotBlank() && descriptor.length<=512 && name.length<=256 && buttons.size<=32)
            require(buttons.map { it.signal }.distinct().size==buttons.size)
            return PenDeviceProfile(descriptor,name,buttons.map(Button::binding))
        }
        companion object { fun from(p:PenDeviceProfile)=Device(p.descriptor,p.name,p.buttons.map(Button::from)) }
    }
    @Serializable private data class Button(val signal:String,val label:String,val action:String,val mode:String,val scope:String,val shape:String,val inclusion:String) {
        fun binding():PenButtonBinding {
            require(signal.isNotBlank() && signal.length<=64 && label.length<=80)
            return PenButtonBinding(signal,label,PenButtonAction.valueOf(action),PenButtonMode.valueOf(mode),PenButtonScope.valueOf(scope),
                LassoSettings(LassoShape.valueOf(shape),LassoInclusion.valueOf(inclusion)))
        }
        companion object { fun from(b:PenButtonBinding)=Button(b.signal,b.label,b.action.name,b.mode.name,b.scope.name,b.lasso.shape.name,b.lasso.inclusion.name) }
    }
    companion object { private const val MAX_BYTES=256*1024 }
}
