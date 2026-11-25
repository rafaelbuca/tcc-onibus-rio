package br.uva.tcconibus;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

/** Recebe o alarme do lembrete de saída e mostra a notificação. */
public class LembreteReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent i) {
        Lembrete.criarCanal(c);
        PendingIntent abrir = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        String texto = i.getStringExtra("texto");
        NotificationCompat.Builder n = new NotificationCompat.Builder(c, Lembrete.CANAL)
                .setSmallIcon(R.drawable.ic_onibus)
                .setContentTitle(i.getStringExtra("titulo"))
                .setContentText(texto)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(texto))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(abrir)
                .setAutoCancel(true);
        try {
            NotificationManagerCompat.from(c).notify(1, n.build());
        } catch (SecurityException semPermissao) {
            // a pessoa tirou a permissão de notificação depois de agendar
        }
    }
}
