package com.sahl.phone

/** Keeps update prompts and permission-return handling bound to the current activity. */
class AppUpdates(private val activity: SahlActivity) {
    private var resumed = false
    private var busy = false
    private var waitingForPermission = false
    private var offer: Updater.Release? = null
    var onStatus: ((String) -> Unit)? = null

    fun onResume() {
        resumed = true
        if (waitingForPermission) {
            waitingForPermission = false
            if (activity.packageManager.canRequestPackageInstalls()) {
                if (!Updater.install(activity)) offer?.let { Updater.openPage(activity, it) }
            } else offer?.let { Updater.openPage(activity, it) }
        }
    }

    fun onPause() { resumed = false }

    fun check(manual: Boolean) {
        if (busy) return
        if (manual) { busy = true; onStatus?.invoke(activity.getString(R.string.update_checking)) }
        Updater.check(activity, manual) { result ->
            busy = false
            result.fold({ release ->
                offer = release
                onStatus?.invoke(if (release == null) activity.getString(R.string.update_current) else activity.getString(R.string.update_available, release.tag))
                if (release != null && resumed) showOffer(release)
            }, { if (manual) onStatus?.invoke(activity.getString(R.string.update_error)) })
        }
    }

    private fun showOffer(release: Updater.Release) {
        activity.sahlAlertDialog(
            title = activity.getString(R.string.update_available, release.tag),
            message = release.notes.ifBlank { null },
            positiveText = activity.getString(R.string.update_now),
            onPositive = { download(release) },
            negativeText = activity.getString(R.string.update_later)
        )
    }

    private fun download(release: Updater.Release) {
        val progress = activity.text(activity.getString(R.string.update_downloading), 15f, activity.col(R.color.text))
        val dialog = activity.sahlAlertDialog(
            title = activity.getString(R.string.update_now),
            contentView = progress
        )
        dialog.setCancelable(false)
        Updater.download(activity, release, { percent ->
            progress.text = activity.getString(R.string.update_progress, percent)
        }, { success ->
            if (dialog.isShowing) dialog.dismiss()
            if (!success) {
                activity.sahlAlertDialog(
                    title = activity.getString(R.string.update_error),
                    message = activity.getString(R.string.update_open_browser),
                    positiveText = activity.getString(R.string.update_browser),
                    onPositive = { Updater.openPage(activity, release) },
                    negativeText = activity.getString(R.string.update_later)
                )
            } else {
                waitingForPermission = !activity.packageManager.canRequestPackageInstalls()
                if (!Updater.install(activity)) {
                    waitingForPermission = false
                    Updater.openPage(activity, release)
                }
            }
        })
    }
}
