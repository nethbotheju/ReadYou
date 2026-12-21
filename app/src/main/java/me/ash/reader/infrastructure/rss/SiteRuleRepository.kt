package me.ash.reader.infrastructure.rss

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

@Singleton
class SiteRuleRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val index: SiteRuleIndex by lazy {
        val text = context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
        SiteRuleIndex.fromJson(text)
    }

    val source: SiteRulesSource
        get() = index.source

    fun ruleFor(url: String): SiteFetchRule? = index.ruleFor(url)
        .also { rule ->
            if (rule != null) {
                Timber.tag("SiteRule").d("Applying %s to %s", rule, url)
            }
        }

    private companion object {
        const val ASSET_NAME = "site_rules.json"
    }
}
