package com.andyvale.notetaking.data.library

internal interface LibraryIndexStore {
    suspend fun load(): LibraryIndex
    suspend fun write(index: LibraryIndex)
}
