package me.ash.reader.domain.service

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.domain.model.general.toVersion
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.di.MainDispatcher
import me.ash.reader.infrastructure.net.Download
import me.ash.reader.infrastructure.net.NetworkDataSource
import me.ash.reader.infrastructure.net.downloadToFileWithProgress
import me.ash.reader.infrastructure.preference.*
import me.ash.reader.infrastructure.preference.NewVersionSizePreference.formatSize
import me.ash.reader.ui.ext.getCurrentVersion
import java.time.Instant
import me.ash.reader.ui.ext.getLatestApk
import me.ash.reader.ui.ext.isNightly
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.ext.skipVersionNumber
import javax.inject.Inject

class AppService @Inject constructor(
    @ApplicationContext
    private val context: Context,
    private val networkDataSource: NetworkDataSource,
    @IODispatcher
    private val ioDispatcher: CoroutineDispatcher,
    @MainDispatcher
    private val mainDispatcher: CoroutineDispatcher,
) {

    suspend fun checkUpdate(showToast: Boolean = true): Boolean? = withContext(ioDispatcher) {
        try {
            val nightly = isNightly
            val url =
                context.getString(
                    if (nightly) R.string.nightly_update_link else R.string.update_link
                )
            val response = networkDataSource.getReleaseLatest(url)
            when {
                response.code() == 403 -> {
                    withContext(mainDispatcher) {
                        if (showToast) context.showToast(context.getString(R.string.rate_limit))
                    }
                    return@withContext null
                }

                response.body() == null -> {
                    withContext(mainDispatcher) {
                        if (showToast) context.showToast(context.getString(R.string.check_failure))
                    }
                    return@withContext null
                }
            }
            val latest = response.body()!!
            val updateAvailable =
                if (nightly) {
                    val publishedAt = parseTimestamp(latest.published_at ?: latest.created_at)
                    val installedAt =
                        context.packageManager
                            .getPackageInfo(context.packageName, 0)
                            .lastUpdateTime
                    publishedAt != null && publishedAt > installedAt
                } else {
                    val skipVersion = context.skipVersionNumber.toVersion()
                    val currentVersion = context.getCurrentVersion()
                    val latestVersion = latest.tag_name.toVersion()
                    latestVersion.whetherNeedUpdate(currentVersion, skipVersion)
                }
            if (updateAvailable) {
                val latestLog = latest.body ?: ""
                val latestPublishDate = latest.published_at ?: latest.created_at ?: ""
                val assets = latest.assets.orEmpty()
                val apkAssets =
                    assets.filter { it.name?.endsWith(".apk", ignoreCase = true) == true }
                val preferredAsset =
                    if (me.ash.reader.BuildConfig.HAS_KOKORO) {
                        apkAssets.firstOrNull {
                            it.name?.contains("Kokoro", ignoreCase = true) == true
                        }
                    } else {
                        apkAssets.firstOrNull {
                            it.name?.contains("Kokoro", ignoreCase = true) == false
                        }
                    }
                val asset =
                    preferredAsset
                        ?: apkAssets.firstOrNull()
                        ?: assets.firstOrNull()
                val latestSize = asset?.size ?: 0
                val latestDownloadUrl = asset?.browser_download_url ?: ""
                val latestVersion =
                    if (nightly) context.getCurrentVersion() else latest.tag_name.toVersion()
                NewVersionNumberPreference.put(context, this, latestVersion.toString())
                NewVersionLogPreference.put(context, this, latestLog)
                NewVersionPublishDatePreference.put(context, this, latestPublishDate)
                NewVersionSizePreference.put(context, this, latestSize.formatSize())
                NewVersionDownloadUrlPreference.put(context, this, latestDownloadUrl)
                true
            } else {
                if (nightly) clearUpdateInfo(this)
                false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Log.e("RLog", "checkUpdate: ${e.message}")
            withContext(mainDispatcher) {
                if (showToast) context.showToast(context.getString(R.string.check_failure))
            }
            null
        }
    }

    private fun parseTimestamp(value: String?): Long? =
        value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private fun clearUpdateInfo(scope: CoroutineScope) {
        NewVersionNumberPreference.put(context, scope, "")
        NewVersionLogPreference.put(context, scope, "")
        NewVersionPublishDatePreference.put(context, scope, "")
        NewVersionSizePreference.put(context, scope, "")
        NewVersionDownloadUrlPreference.put(context, scope, "")
    }

    suspend fun downloadFile(url: String): Flow<Download> =
        withContext(ioDispatcher) {
            Log.i("RLog", "downloadFile start: $url")
            try {
                return@withContext networkDataSource.downloadFile(url)
                    .downloadToFileWithProgress(context.getLatestApk())
            } catch (e: Exception) {
                e.printStackTrace()
                Log.e("RLog", "downloadFile: ${e.message}")
                withContext(mainDispatcher) {
                    context.showToast(context.getString(R.string.download_failure))
                }
            }
            emptyFlow()
        }
}
