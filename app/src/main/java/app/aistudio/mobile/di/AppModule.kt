package app.aistudio.mobile.di

import android.content.Context
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.platform.PlatformFactory
import app.aistudio.mobile.rustbridge.RustCoreFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt hidup hanya di :app (dan perakit manual PlatformFactory di :platform).
 * UI tidak memakai Hilt sama sekali (Treaty B.5): MainActivity menerima
 * UiDependencies jadi dari modul ini.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideCoreGateway(@ApplicationContext context: Context): CoreGateway =
        RustCoreFactory.create(context)

    @Provides
    @Singleton
    fun provideUiDependencies(
        @ApplicationContext context: Context,
        core: CoreGateway,
    ): UiDependencies = PlatformFactory.createUiDependencies(context, core)
}
