package com.lambao.odv.core.domain.usecase.settings

import com.lambao.odv.core.domain.model.ShortRepeat
import com.lambao.odv.core.domain.settings.SettingsPreferences
import kotlinx.coroutines.flow.Flow

/** Khi video ở tab Short phát hết thì lặp mãi hay phát đủ số lần rồi sang video kế tiếp (CD-14, SV-05). */
class ObserveShortRepeatUseCase(
    private val settings: SettingsPreferences,
) {
    operator fun invoke(): Flow<ShortRepeat> = settings.shortRepeat
}
