package com.example.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent

class AuroraWidgetSmallProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        AuroraWidgetDispatcher.refreshFromCacheOrIdle(
            context = context,
            specificSmallIds = appWidgetIds
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (AuroraWidgetDispatcher.handleAction(context, intent.action)) {
            return
        }
        super.onReceive(context, intent)
    }
}
