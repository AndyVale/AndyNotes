package com.andyvale.notetaking.data.library

import android.content.Context
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.EditorPreferencesRepository
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
internal abstract class LibraryBindingsModule {
    @Binds
    @Singleton
    abstract fun bindPageVisualization(implementation: FilePageVisualizationPreferences): com.andyvale.notetaking.core.contracts.PageVisualizationPreferences

    @Binds
    @Singleton
    abstract fun bindTextPreferences(implementation: FileTextPreferences): com.andyvale.notetaking.core.contracts.TextPreferencesRepository
    @Binds
    @Singleton
    abstract fun bindTextDrafts(implementation: FileTextDraftRepository): com.andyvale.notetaking.core.contracts.TextDraftRepository
    @Binds
    @Singleton
    abstract fun bindPenShortcuts(implementation: FilePenShortcutPreferences): com.andyvale.notetaking.core.contracts.PenShortcutPreferencesRepository

    @Binds
    @Singleton
    abstract fun bindEditorPreferences(implementation: FileEditorPreferencesRepository): EditorPreferencesRepository

    @Binds
    @Singleton
    abstract fun bindDocumentRepository(
        implementation: DefaultDocumentRepository,
    ): DocumentRepository
}

@Module
@InstallIn(SingletonComponent::class)
internal object LibraryProvidersModule {
    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun provideDocumentStore(
        @ApplicationContext context: Context,
    ): DocumentStore = FileDocumentStore(
        rootDirectory = File(context.filesDir, "note-library-v1"),
        ioDispatcher = Dispatchers.IO,
        json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        },
    )

    @Provides
    @Singleton
    fun provideLibraryIndexStore(
        @ApplicationContext context: Context,
    ): LibraryIndexStore = FileLibraryIndexStore(
        rootDirectory = File(context.filesDir, "note-library-v1"),
        ioDispatcher = Dispatchers.IO,
        json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        },
    )

    @Provides
    fun provideCurrentTime(): CurrentTime = CurrentTime(System::currentTimeMillis)

    @Provides
    fun provideIdentityGenerator(): IdentityGenerator =
        DefaultDocumentRepository.defaultIdentityGenerator()
}
