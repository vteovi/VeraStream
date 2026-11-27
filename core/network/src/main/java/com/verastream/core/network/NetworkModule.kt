package com.verastream.core.network

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = DefaultHttpClientFactory.create()

    @Provides
    @Singleton
    fun provideHttpEngine(client: OkHttpClient): HttpEngine = OkHttpHttpEngine(client)
}
