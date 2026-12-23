@file:Suppress("SpellCheckingInspection")

package me.ash.reader.ui.ext

import me.ash.reader.BuildConfig

const val GITHUB = "github"
const val FDROID = "fdroid"
const val GOOGLE_PLAY = "googlePlay"
const val NIGHTLY = "nightly"

const val isFDroid = BuildConfig.FLAVOR_channel == FDROID
val isGitHub = BuildConfig.FLAVOR_channel == GITHUB || BuildConfig.FLAVOR_channel == NIGHTLY
val isNightly = BuildConfig.FLAVOR_channel == NIGHTLY
const val isGooglePlay = BuildConfig.FLAVOR_channel == GOOGLE_PLAY
