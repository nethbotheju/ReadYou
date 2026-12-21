@file:Suppress("SpellCheckingInspection")

package me.ash.reader.ui.ext

import me.ash.reader.BuildConfig

const val GITHUB = "github"
const val FDROID = "fdroid"
const val GOOGLE_PLAY = "googlePlay"
const val NIGHTLY = "nightly"

const val isFDroid = BuildConfig.FLAVOR == FDROID
val isGitHub = BuildConfig.FLAVOR == GITHUB || BuildConfig.FLAVOR == NIGHTLY
val isNightly = BuildConfig.FLAVOR == NIGHTLY
const val isGooglePlay = BuildConfig.FLAVOR == GOOGLE_PLAY
