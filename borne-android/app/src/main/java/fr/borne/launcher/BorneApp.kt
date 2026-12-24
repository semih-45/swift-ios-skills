package fr.borne.launcher

import android.app.Application
import android.content.ComponentCallbacks2
import fr.borne.launcher.map.TileRepo
import fr.borne.launcher.music.Library
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.Player
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.Speaker
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.Trip
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.Type

class BorneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Type.init(this)
        Theme.refresh()
        Http.init(this)
        LocationHub.init(this)
        Trip.restore()
        TileRepo.init(this)
        Speaker.init(this)
        Nav.init(this)
        Apps.init(this)
        Player.init(this)
        Library.init(this)
        MediaHub.init(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) TileRepo.trimMemory()
    }
}
