package com.lambao.odv.core.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lambao.odv.core.designsystem.theme.ODVMediaColors
import com.lambao.odv.core.designsystem.theme.ODVSize
import com.lambao.odv.core.designsystem.theme.ODVTheme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Giữ yên ngón tay trên thanh tua chừng này thì hủy lần tua (VD-22, SV-07). */
private const val SCRUB_HOLD_CANCEL_MS = 5_000L

/** Ngón tay xê dịch dưới chừng này (phần của chiều rộng thanh) vẫn tính là giữ yên: ngón tay luôn rung nhẹ. */
private const val SCRUB_HOLD_SLOP = 0.02f

/**
 * Một lần kéo thanh tua, dùng chung cho màn Xem video và tab Short. Video vẫn phát trong lúc kéo; chỉ khi nhả tay mới tua tới [finish].
 * Giữ yên quá 5 giây thì lần kéo bị hủy ([cancel]): thanh trở về vị trí đang phát và mọi di chuyển sau đó bị bỏ qua cho tới khi nhả tay.
 */
@Stable
class ODVScrubState internal constructor() {
    /** Vị trí đang kéo 0..1; null khi không kéo hoặc đã hủy. */
    var fraction: Float? by mutableStateOf(null)
        private set

    /** Vị trí kéo gần nhất, giữ lại sau khi kết thúc để khung xem trước mờ đi tại chỗ thay vì nhảy về vị trí đang phát. */
    var lastFraction: Float by mutableStateOf(0f)
        private set

    val isActive: Boolean get() = fraction != null

    /** Ngón tay còn trên thanh tua, kể cả khi lần kéo đã bị hủy: chưa được tự chuyển hay phát lại video ngay dưới ngón tay. */
    val isHeld: Boolean get() = isActive || cancelled

    /** Đổi mỗi khi ngón tay thật sự di chuyển (hoặc bắt đầu lần kéo mới) để tính lại 5 giây. */
    internal var holdTick by mutableIntStateOf(0)
        private set
    private var holdAnchor = 0f
    private var cancelled by mutableStateOf(false)

    /** Ngón tay đang ở [value]. False nếu lần kéo này đã bị hủy: nơi gọi không làm gì. */
    fun update(value: Float): Boolean {
        if (cancelled) return false
        if (fraction == null || abs(value - holdAnchor) > SCRUB_HOLD_SLOP) {
            holdAnchor = value
            holdTick++
        }
        fraction = value
        lastFraction = value
        return true
    }

    /** Nhả tay: vị trí cần tua tới, hoặc null nếu lần kéo đã bị hủy. */
    fun finish(): Float? {
        val target = fraction
        fraction = null
        cancelled = false
        return target
    }

    /** Bỏ lần kéo đang dở, không tua. Không làm gì khi không đang kéo. */
    fun cancel() {
        if (fraction == null) return
        fraction = null
        cancelled = true
    }

    /** Cử chỉ bị hệ thống lấy mất hoặc thanh tua rời màn: không tua, và quên luôn cả cờ hủy vì sự kiện nhả tay sẽ không tới nữa. */
    fun reset() {
        fraction = null
        cancelled = false
    }
}

/** [ODVScrubState] kèm hẹn giờ hủy khi giữ yên 5 giây; lúc hủy máy rung nhẹ và gọi [onHoldCancelled]. */
@Composable
fun rememberODVScrubState(onHoldCancelled: () -> Unit): ODVScrubState {
    val state = remember { ODVScrubState() }
    val cancelled by rememberUpdatedState(onHoldCancelled)
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state.isActive, state.holdTick) {
        if (!state.isActive) return@LaunchedEffect
        delay(SCRUB_HOLD_CANCEL_MS)
        state.cancel()
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        cancelled()
    }
    return state
}

/**
 * Khung xem trước khi kéo thanh tua (mục 4.5): ảnh ở thời điểm đang kéo, thời gian ngay dưới, **tâm bám theo con trỏ** và dừng ở mép khi sát hai đầu.
 * Đặt trong vùng rộng đúng bằng rãnh của thanh tua để [position] khớp với núm. Ảnh 160 × 90 (video ngang) hoặc 90 × 160 (video dọc).
 *
 * @param frame null khi chưa có ảnh: chỉ hiện thời gian, vẫn bám theo con trỏ.
 * @param position vị trí con trỏ trong 0..1; [edge] khoảng chừa tối thiểu ở hai mép.
 */
@Composable
fun ODVViewerSeekPreview(
    frame: ImageBitmap?,
    timeText: String,
    position: Float,
    modifier: Modifier = Modifier,
    edge: Dp = 0.dp,
) {
    Layout(
        content = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (frame != null) {
                    val upright = frame.height > frame.width
                    Image(
                        bitmap = frame,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(
                                width = if (upright) ODVSize.seekPreviewShort else ODVSize.seekPreviewLong,
                                height = if (upright) ODVSize.seekPreviewLong else ODVSize.seekPreviewShort,
                            )
                            .clip(ODVTheme.shapes.sm)
                            .background(ODVMediaColors.background),
                    )
                }
                ODVViewerPill(text = timeText, mono = true)
            }
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val content = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val margin = edge.roundToPx()
        val furthest = (width - content.width - margin).coerceAtLeast(margin)
        val x = (width * position.coerceIn(0f, 1f) - content.width / 2f).roundToInt().coerceIn(margin, furthest)
        // place chứ không placeRelative: thanh tua luôn chạy từ trái sang phải.
        layout(width, content.height) { content.place(x, 0) }
    }
}
