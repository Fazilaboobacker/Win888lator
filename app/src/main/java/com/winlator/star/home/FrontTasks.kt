package com.winlator.star.home

import android.content.Intent
import com.winlator.star.lock.LockActivity

/**
 * The home and lock screens are tasks of their own. Android tells every service of the app when one of the app's tasks
 * goes, and the game's service takes that as "swiped away in Recents" and ends the game: not for these two.
 */
object FrontTasks {
    @JvmStatic
    fun isFront(rootIntent: Intent?): Boolean = isFront(rootIntent?.component?.className)

    fun isFront(className: String?): Boolean = className == LockActivity::class.java.name || className == HomeActivity::class.java.name
}
