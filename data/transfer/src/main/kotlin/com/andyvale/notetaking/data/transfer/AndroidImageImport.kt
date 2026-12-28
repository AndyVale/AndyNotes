package com.andyvale.notetaking.data.transfer

import android.content.Context
import com.andyvale.notetaking.core.contracts.ImageImport
import com.andyvale.notetaking.core.contracts.ImageImportResult
import com.andyvale.notetaking.core.contracts.ImageImportResult.Failure
import com.andyvale.notetaking.core.document.GraphicAsset
import com.andyvale.notetaking.engine.image.StillImage
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Module
@InstallIn(SingletonComponent::class)
abstract class ImageImportModule {
    @Binds abstract fun images(importer: AndroidImageImport): ImageImport
}

@Singleton
class AndroidImageImport @Inject constructor(@ApplicationContext context: Context) : ImageImport {
    private val provider = GrantedInputIo(context)

    override suspend fun read(token: String): ImageImportResult {
        val bytes = try {
            provider.readImage(token, GraphicAsset.MAX_BYTES)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImportRejected) {
            return if (e.problem == ImportProblem.INPUT_SIZE) Failure.TOO_LARGE else Failure.UNAVAILABLE
        } catch (_: Exception) {
            return Failure.UNAVAILABLE
        }
        // Verify a real decode before the command can enter history. The store syncs
        // the immutable source before publishing any page that references it.
        return withContext(Dispatchers.Default) {
            try {
                StillImage.decode(bytes, 2048).recycle()
                ImageImportResult.Ready(GraphicAsset.fromBytes(bytes))
            } catch (e: CancellationException) {
                throw e
            } catch (_: StillImage.TooLarge) {
                Failure.TOO_LARGE
            } catch (_: Exception) {
                Failure.INVALID
            }
        }
    }
}
