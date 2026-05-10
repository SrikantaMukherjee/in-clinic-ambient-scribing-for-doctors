package com.ambientprescription.di

import android.content.Context
import androidx.room.Room
import com.ambientprescription.BuildConfig
import com.ambientprescription.data.local.AppDatabase
import com.ambientprescription.nlp.GeminiMedicalNLP
import com.ambientprescription.nlp.GoogleTranslationManager
import com.ambientprescription.nlp.SpeechTranscriptionManager
import com.google.ai.client.generativeai.GenerativeModel
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "ambient_prescription_db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BODY
                    else HttpLoggingInterceptor.Level.NONE
        }
        return OkHttpClient.Builder()
            .addInterceptor(logging)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideGenerativeModel(): GenerativeModel =
        GenerativeModel(
            modelName = "gemini-1.5-pro",
            apiKey = BuildConfig.GEMINI_API_KEY
        )

    @Provides
    @Singleton
    fun provideGeminiMedicalNLP(model: GenerativeModel): GeminiMedicalNLP =
        GeminiMedicalNLP(model)

    @Provides
    @Singleton
    fun provideSpeechTranscriptionManager(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient
    ): SpeechTranscriptionManager =
        SpeechTranscriptionManager(context, okHttpClient, BuildConfig.GOOGLE_CLOUD_API_KEY)

    @Provides
    @Singleton
    fun provideGoogleTranslationManager(okHttpClient: OkHttpClient): GoogleTranslationManager =
        GoogleTranslationManager(okHttpClient, BuildConfig.GOOGLE_CLOUD_API_KEY)
}
