package com.pdfmapgps

import android.app.Application
import com.pdfmapgps.data.MapRepository
import com.pdfmapgps.location.CompassTracker
import com.pdfmapgps.location.LocationTracker

class PdfMapGpsApp : Application() {
    lateinit var mapRepository: MapRepository
        private set
    lateinit var locationTracker: LocationTracker
        private set
    lateinit var compassTracker: CompassTracker
        private set

    override fun onCreate() {
        super.onCreate()
        mapRepository = MapRepository(applicationContext)
        locationTracker = LocationTracker(applicationContext)
        compassTracker = CompassTracker(applicationContext)
    }
}
