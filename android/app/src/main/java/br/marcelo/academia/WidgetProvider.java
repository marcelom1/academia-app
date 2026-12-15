package br.marcelo.academia;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.RemoteViews;
import org.json.JSONObject;

/** Widget da tela inicial. Os dados vêm da página (Android.setWidget) cada vez que o app abre. */
public class WidgetProvider extends AppWidgetProvider {
    static final String PREFS = "widget", KEY = "json";

    static void save(Context ctx, String json) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json).apply();
        AppWidgetManager m = AppWidgetManager.getInstance(ctx);
        int[] ids = m.getAppWidgetIds(new ComponentName(ctx, WidgetProvider.class));
        for (int id : ids) m.updateAppWidget(id, build(ctx));
    }

    @Override public void onUpdate(Context ctx, AppWidgetManager m, int[] ids) {
        for (int id : ids) m.updateAppWidget(id, build(ctx));
    }

    static RemoteViews build(Context ctx) {
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget);
        Intent open = new Intent(ctx, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.wRoot, PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            JSONObject o = new JSONObject(p.getString(KEY, "{}"));
            if (!o.has("kg")) throw new Exception();
            v.setTextViewText(R.id.wTop, o.optString("name") + " · " + o.optString("date"));
            v.setTextViewText(R.id.wKg, o.optString("kg") + " kg");
            String d = o.optString("delta"), t = o.optString("trend"), g = o.optString("goal");
            StringBuilder b = new StringBuilder();
            if (!d.isEmpty()) b.append(d).append(" kg");
            if (!t.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(t);
            if (!g.isEmpty()) b.append(b.length() > 0 ? " · meta " : "meta ").append(g);
            v.setTextViewText(R.id.wSub, b.toString());
            v.setViewVisibility(R.id.wSub, b.length() > 0 ? View.VISIBLE : View.GONE);
            int dir = o.optInt("dir");
            v.setTextColor(R.id.wSub, dir > 0 ? 0xFFFF8A5B : dir < 0 ? 0xFF5BD08A : 0xFF9A9CA3);
        } catch (Exception e) {
            v.setTextViewText(R.id.wTop, "Academia");
            v.setTextViewText(R.id.wKg, "—");
            v.setTextViewText(R.id.wSub, "Abra o app para carregar");
            v.setTextColor(R.id.wSub, 0xFF9A9CA3);
        }
        return v;
    }
}
