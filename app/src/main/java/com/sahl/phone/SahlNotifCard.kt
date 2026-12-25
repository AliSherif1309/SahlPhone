package com.sahl.phone

import android.app.Notification
import android.content.Context
import android.view.View
import android.widget.RemoteViews

/**
 * Shared emerald-pine + gold-accent notification card helper for smart reminders
 * and post-call summaries. Uses [Notification.DecoratedCustomViewStyle] so the
 * system header, actions, and accessibility remain native.
 */
internal object SahlNotifCard {
    enum class Tone(
        val pillBgRes: Int,
        val pillTextColor: Int,
        val iconRes: Int,
    ) {
        REMINDER(
            pillBgRes = R.drawable.bg_sahl_notif_pill_gold,
            pillTextColor = 0xFFF5C84C.toInt(),
            iconRes = R.drawable.ic_bell,
        ),
        POST_CALL(
            pillBgRes = R.drawable.bg_sahl_notif_pill_mint,
            pillTextColor = 0xFF80E5C8.toInt(),
            iconRes = R.drawable.ic_call,
        ),
    }

    fun apply(
        ctx: Context,
        builder: Notification.Builder,
        tone: Tone,
        badge: String,
        headline: String,
        subtitle: String,
        meta: String? = null,
        whenMs: Long = 0L,
    ): Notification.Builder {
        CallNotificationTimestamp.applyWhen(builder, whenMs)
        val compact = buildViews(ctx, R.layout.notif_sahl_card_compact, tone, badge, headline, subtitle, meta)
        val expanded = buildViews(ctx, R.layout.notif_sahl_card_expanded, tone, badge, headline, subtitle, meta)
        return builder
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)
    }

    fun applyMissedCall(
        ctx: Context,
        builder: Notification.Builder,
        badge: String,
        heroName: String,
        subtitle: String,
        whenMs: Long = 0L,
    ): Notification.Builder {
        builder.setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(SahlNotif.URGENT)
            .setContentTitle(heroName)
            .setContentText("$badge · $subtitle")
        CallNotificationTimestamp.applyWhen(builder, whenMs)
        runCatching {
            val compact = buildPriorityViews(ctx, R.layout.notif_missed_compact, badge, heroName, subtitle)
            val expanded = buildPriorityViews(ctx, R.layout.notif_missed_expanded, badge, heroName, subtitle)
            builder.setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(compact)
                .setCustomBigContentView(expanded)
        }
        return builder
    }

    fun applyNoAnswer(
        ctx: Context,
        builder: Notification.Builder,
        badge: String,
        heroName: String,
        subtitle: String,
        whenMs: Long = 0L,
    ): Notification.Builder {
        builder.setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(SahlNotif.AMBER)
            .setContentTitle(heroName)
            .setContentText("$badge · $subtitle")
        CallNotificationTimestamp.applyWhen(builder, whenMs)
        runCatching {
            val compact = buildPriorityViews(ctx, R.layout.notif_no_answer_compact, badge, heroName, subtitle)
            val expanded = buildPriorityViews(ctx, R.layout.notif_no_answer_expanded, badge, heroName, subtitle)
            builder.setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(compact)
                .setCustomBigContentView(expanded)
        }
        return builder
    }

    private fun buildPriorityViews(
        ctx: Context,
        layoutRes: Int,
        badge: String,
        heroName: String,
        subtitle: String,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, layoutRes)
        rv.setTextViewText(R.id.notif_badge_text, badge)
        rv.setTextViewText(R.id.notif_hero_name, heroName)
        if (subtitle.isNotBlank()) {
            rv.setViewVisibility(R.id.notif_subtitle, View.VISIBLE)
            rv.setTextViewText(R.id.notif_subtitle, subtitle)
        } else {
            rv.setViewVisibility(R.id.notif_subtitle, View.GONE)
        }
        return rv
    }

    private fun buildViews(
        ctx: Context,
        layoutRes: Int,
        tone: Tone,
        badge: String,
        headline: String,
        subtitle: String,
        meta: String?,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, layoutRes)
        rv.setImageViewResource(R.id.notif_icon, tone.iconRes)
        rv.setInt(R.id.notif_icon, "setColorFilter", tone.pillTextColor)
        rv.setInt(R.id.notif_pill, "setBackgroundResource", tone.pillBgRes)
        rv.setTextColor(R.id.notif_pill, tone.pillTextColor)
        rv.setTextViewText(R.id.notif_pill, badge)
        rv.setTextViewText(R.id.notif_headline, headline)
        if (subtitle.isNotBlank()) {
            rv.setViewVisibility(R.id.notif_subtitle, View.VISIBLE)
            rv.setTextViewText(R.id.notif_subtitle, subtitle)
        } else {
            rv.setViewVisibility(R.id.notif_subtitle, View.GONE)
        }
        if (layoutRes == R.layout.notif_sahl_card_expanded) {
            if (!meta.isNullOrBlank()) {
                rv.setViewVisibility(R.id.notif_meta, View.VISIBLE)
                rv.setTextViewText(R.id.notif_meta, meta)
            } else {
                rv.setViewVisibility(R.id.notif_meta, View.GONE)
            }
        }
        return rv
    }
}
