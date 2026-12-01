package com.watchage.requiem

import androidx.core.content.FileProvider

/**
 * Its own FileProvider subclass, so the Requiem's saved WAV files have their own authority and path
 * list and the Portrait's provider is left alone (a manifest cannot list the same class twice).
 */
class RequiemFileProvider : FileProvider()
