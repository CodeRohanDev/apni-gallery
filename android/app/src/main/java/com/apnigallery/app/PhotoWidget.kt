package com.apnigallery.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** The newest photo sent to the whole family, on the phone's home screen. */
class PhotoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val hold = goAsync() // Android allows about 10 seconds
        appScope.launch { try { withTimeout(8_000) { draw(context) } } catch (e: Exception) { Log.w("ApniGallery", "Widget not updated", e) } finally { hold.finish() } }
    }

    companion object {
        private fun name(context: Context) = ComponentName(context, PhotoWidget::class.java)
        fun refresh(context: Context) { appScope.launch { try { draw(context) } catch (e: Exception) { Log.w("ApniGallery", "Widget not updated", e) } } }
        /** Asks the home screen to add it; false when this launcher can't. */
        fun pin(context: Context) = AppWidgetManager.getInstance(context).run { isRequestPinAppWidgetSupported && requestPinAppWidget(name(context), null, null) }

        /** The sender in a white ring: their picture, or their first letter. */
        private suspend fun face(m: Member): Bitmap {
            val picture = if (m.photo > 0) try { Api.bytes("/members/${m.id}/photo").let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (e: java.io.IOException) { null } catch (e: ApiException) { null } else null
            val out = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            val c = Canvas(out); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            p.color = Color.WHITE; c.drawCircle(60f, 60f, 60f, p)
            if (picture != null) {
                p.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { val k = 108f / minOf(picture.width, picture.height); setScale(k, k); postTranslate(60 - picture.width * k / 2, 60 - picture.height * k / 2) }) }
                c.drawCircle(60f, 60f, 54f, p)
            } else {
                p.color = 0xFFFFB31F.toInt(); c.drawCircle(60f, 60f, 54f, p)
                p.color = 0xFF11153B.toInt(); p.textSize = 60f; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
                c.drawText(m.name.take(1).uppercase(), 60f, 60 - (p.ascent() + p.descent()) / 2, p)
            }
            return out
        }

        private suspend fun draw(context: Context) {
            val m = AppWidgetManager.getInstance(context)
            if (m.getAppWidgetIds(name(context)).isEmpty()) return
            val v = RemoteViews(context.packageName, R.layout.widget)
            val item = if (Api.signedIn.value) Api.call("GET", "/media?latest=1").getJSONArray("items").objects().firstOrNull() else null
            val id = item?.getString("id")
            if (item != null) {
                val b = Api.bytes("/media/$id/thumb")
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(b, 0, b.size, it) }
                v.setImageViewBitmap(R.id.photo, BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = if (maxOf(size.outWidth, size.outHeight) > 1200) 2 else 1 }))
                val f = Api.family()
                val owner = item.getString("owner_id")
                v.setTextViewText(R.id.who, if (owner == f.me) tr("Sent by you", "आपने भेजा") else f.nameOf(owner).let { tr("From $it", "$it ने भेजा") })
                item.optLong("taken_at").takeIf { it > 0 }?.let { v.setTextViewText(R.id.day, format(it, "d MMMM yyyy")); v.setViewVisibility(R.id.day, View.VISIBLE) }
                f.members.find { it.id == owner }?.let { v.setImageViewBitmap(R.id.face, face(it)); v.setViewVisibility(R.id.face, View.VISIBLE) }
            } else {
                v.setImageViewBitmap(R.id.photo, null)
                v.setTextViewText(R.id.who, if (Api.signedIn.value) tr("The first family photo will show here", "परिवार की पहली फ़ोटो यहाँ दिखेगी") else tr("Open Apni Gallery and join your family", "Apni Gallery खोलें और परिवार से जुड़ें"))
            }
            val open = Intent(context, MainActivity::class.java).setAction("widget").putExtra("photo", id).putExtra("family", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            v.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            m.updateAppWidget(name(context), v)
        }
    }
}
