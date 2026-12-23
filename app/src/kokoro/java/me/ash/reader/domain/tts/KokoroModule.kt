package me.ash.reader.domain.tts

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import me.ash.reader.infrastructure.tts.SherpaKokoroTtsBackend

@Module
@InstallIn(SingletonComponent::class)
abstract class KokoroModule {
    @Binds
    @Singleton
    abstract fun bindKokoroTtsBackend(impl: SherpaKokoroTtsBackend): KokoroTtsBackend
}
