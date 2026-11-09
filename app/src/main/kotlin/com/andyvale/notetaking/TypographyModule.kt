package com.andyvale.notetaking

import android.content.Context
import com.andyvale.notetaking.core.contracts.TextMeasurer
import com.andyvale.notetaking.core.contracts.TextMeasurement
import com.andyvale.notetaking.engine.text.TextTypesetter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import com.andyvale.notetaking.core.document.*

@Module
@InstallIn(SingletonComponent::class)
object TypographyModule {
    @Provides @Singleton
    fun textMeasurer(@ApplicationContext context: Context): TextMeasurer {
        val typesetter=TextTypesetter(context)
        return object:TextMeasurer {
            override suspend fun measure(text:String,style:TextStyle,widthPoints:Float?) =
                measureContent(text,style,widthPoints,TextContentType.PLAIN,emptyList())
            override suspend fun measureContent(text:String,style:TextStyle,widthPoints:Float?,type:TextContentType,sizes:List<TextSizeRange>) =
                runInterruptible(Dispatchers.Default) {
                    val prepared=typesetter.prepare(text,style,widthPoints,type,sizes)
                    TextMeasurement(prepared.widthPoints,prepared.heightPoints,prepared.paintedBounds)
                }
            override suspend fun measureNative(text:String,style:TextStyle)=runInterruptible(Dispatchers.Default) {
                val prepared=typesetter.prepare(text,style,nativeLayout=true)
                TextMeasurement(prepared.widthPoints,prepared.heightPoints,prepared.paintedBounds)
            }
            override suspend fun atomicRanges(text:String,type:TextContentType)=runInterruptible(Dispatchers.Default) {
                typesetter.atomicRanges(text,type)
            }
        }
    }
}
