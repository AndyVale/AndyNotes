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

@Module
@InstallIn(SingletonComponent::class)
object TypographyModule {
    @Provides @Singleton
    fun textMeasurer(@ApplicationContext context: Context): TextMeasurer {
        val typesetter=TextTypesetter(context)
        return TextMeasurer { body,style -> withContext(Dispatchers.Default) {
            val prepared=typesetter.prepare(body,style)
            TextMeasurement(prepared.widthPoints,prepared.heightPoints)
        } }
    }
}
