package com.aicode.feature.agent.presentation.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.aicode.MainActivity
import com.aicode.R
import com.aicode.core.util.FileLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * vivo「原子岛 / 工作岛」试点适配（Android 16 标准 Live Updates 之前的老设备兜底）。
 *
 * 背景（本机实测，vivo V2172A / Funtouch OS 15 / API 35）：
 * - 系统 SystemUI 内含 `com.vivo.systemui.island.SystemUIIslandServiceIf` / `ITransIsland`，
 *   `Settings.Secure` 有 `vivo_trans_island_mode=1`，`dumpsys notification` 有独立的 `Island Info` 段；
 * - AOSP 的 `POST_PROMOTED_NOTIFICATIONS`（Live Updates）是 API 36 起才有，本机 API 35 不认；
 * - 已观察到第三方应用（cc.codroid）用通知通道 id `work_island`（名称「工作岛（实时状态）」）
 *   接入了这块岛 —— 说明约定是「通道 id + 一条常驻通知」，不需要系统签名。
 *
 * 因此这里按同一约定试点：AI 后台运行时，在 `work_island` 通道上同步一条静默常驻通知，
 * 内容与实时通知一致（状态 + 会话标题）。岛是否采纳由 vivo SystemUI 决定，
 * 真机上看岛有没有内容即可判定；不采纳也只是多一条被折叠的普通通知，不影响原实时通知。
 */
@Singleton
class VivoIslandNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        const val TAG = "VivoIslandNotifier"

        /** vivo SystemUI 认的工作岛通道 id（与已接入的第三方应用保持一致）。 */
        const val CHANNEL_ID = "work_island"

        /** 独立通知 id，避免和实时通知（1002）、审批通知互相覆盖。 */
        const val NOTIFICATION_ID = 1003

        /** 系统里岛的开关；读不到或不为 1 视为不支持/已关闭。 */
        const val SETTING_ISLAND_MODE = "vivo_trans_island_mode"
    }

    /** 系统是否启用了岛。非 vivo / 未启用时一律返回 false，调用方直接跳过。 */
    fun isEnabled(): Boolean = runCatching {
        Settings.Secure.getInt(context.contentResolver, SETTING_ISLAND_MODE, 0) == 1
    }.getOrDefault(false)

    /** 投递/更新岛上的状态卡片。[statusText] 作为标题（短），[detail] 作为正文。 */
    fun show(statusText: String, detail: String) {
        if (!isEnabled()) return
        runCatching {
            ensureChannel()
            val openAppIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(statusText)
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setContentIntent(openAppIntent)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            FileLogger.d(TAG, "工作岛通知已投递：$statusText")
        }.onFailure { FileLogger.w(TAG, "投递工作岛通知失败", it) }
    }

    /** 撤销岛上的卡片（前台 / 任务结束 / 开关关闭）。 */
    fun cancel() {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }

    /**
     * 懒创建通道：只有真的要用时才建，避免在非 vivo 设备上凭空多出一个用户看不懂的通道。
     * 重要度用 DEFAULT 且静音 —— 与已接入第三方应用的通道参数（importance=3、无声、无角标）对齐。
     */
    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_work_island),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_work_island_desc)
            setShowBadge(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
        FileLogger.d(TAG, "已创建工作岛通道 $CHANNEL_ID")
    }
}