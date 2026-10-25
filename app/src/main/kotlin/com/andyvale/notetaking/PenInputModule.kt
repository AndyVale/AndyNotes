package com.andyvale.notetaking

import android.content.Context
import com.andyvale.notetaking.core.contracts.PenDeviceCatalog
import com.andyvale.notetaking.engine.ink.AndroidPenDeviceCatalog
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PenInputModule {
    @Provides @Singleton
    fun penDevices(@ApplicationContext context:Context):PenDeviceCatalog=AndroidPenDeviceCatalog(context)
}
