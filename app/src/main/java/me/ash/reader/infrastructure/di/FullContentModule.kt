package me.ash.reader.infrastructure.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import me.ash.reader.infrastructure.rss.RenderedPageFetcher
import me.ash.reader.infrastructure.rss.WebViewRenderedPageFetcher

@Module
@InstallIn(SingletonComponent::class)
abstract class FullContentModule {

    @Binds
    @Singleton
    abstract fun bindRenderedPageFetcher(impl: WebViewRenderedPageFetcher): RenderedPageFetcher
}
