package com.andyvale.notetaking

import com.andyvale.notetaking.core.contracts.ShapeRecognizer
import com.andyvale.notetaking.engine.recognition.GeometricShapeRecognizer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object RecognitionModule {
    @Provides fun recognizer(): ShapeRecognizer = GeometricShapeRecognizer()
}
