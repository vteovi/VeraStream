package com.verastream.core.database

import android.content.Context
import androidx.room.Room
import com.verastream.core.database.dao.CategoryDao
import com.verastream.core.database.dao.FavoriteDao
import com.verastream.core.database.dao.SearchHistoryDao
import com.verastream.core.database.dao.SourceDao
import com.verastream.core.database.dao.WatchHistoryDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): VeraDatabase =
        Room.databaseBuilder(context, VeraDatabase::class.java, VeraDatabase.NAME)
            .addMigrations(VeraDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideSourceDao(db: VeraDatabase): SourceDao = db.sourceDao()

    @Provides
    fun provideCategoryDao(db: VeraDatabase): CategoryDao = db.categoryDao()

    @Provides
    fun provideFavoriteDao(db: VeraDatabase): FavoriteDao = db.favoriteDao()

    @Provides
    fun provideWatchHistoryDao(db: VeraDatabase): WatchHistoryDao = db.watchHistoryDao()

    @Provides
    fun provideSearchHistoryDao(db: VeraDatabase): SearchHistoryDao = db.searchHistoryDao()
}
