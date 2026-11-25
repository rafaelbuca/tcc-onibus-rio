package br.uva.tcconibus;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Lembrete de saída: uma notificação local alguns minutos antes da hora de
 * sair de casa para pegar o primeiro ônibus. Só um lembrete por vez (agendar
 * de novo substitui o anterior). Não acompanha o ônibus: é o mesmo horário
 * estimado que o app mostra.
 */
final class Lembrete {

    static final String CANAL = "lembretes";
    static final int ANTECEDENCIA_MIN = 5;
    private static final int CODIGO = 1;

    private Lembrete() {
    }

    /** Hora de sair e hora do aviso (ms), a partir da consulta e da opção. */
    static final class Horarios {
        final long saida, aviso;

        Horarios(long saida, long aviso) {
            this.saida = saida;
            this.aviso = aviso;
        }
    }

    /**
     * Sair = horário de embarque do 1º ônibus menos a caminhada até o ponto,
     * no dia da consulta (passa para o dia seguinte se o embarque cruzar a
     * meia-noite). Nunca antes do horário de saída que a pessoa escolheu.
     */
    static Horarios calcular(String horaConsultaIso, String horarioEmbarque, int caminhadaMin) {
        Calendar consulta = Calendar.getInstance();
        try {
            consulta.setTime(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT)
                    .parse(horaConsultaIso));
        } catch (ParseException | NullPointerException e) {
            // sem a hora da consulta (exemplo gravado): usa agora
        }
        Calendar emb = (Calendar) consulta.clone();
        try {
            emb.set(Calendar.HOUR_OF_DAY, Integer.parseInt(horarioEmbarque.substring(0, 2)) % 24);
            emb.set(Calendar.MINUTE, Integer.parseInt(horarioEmbarque.substring(3, 5)));
            emb.set(Calendar.SECOND, 0);
            emb.set(Calendar.MILLISECOND, 0);
        } catch (RuntimeException e) {
            return null;
        }
        if (emb.getTimeInMillis() < consulta.getTimeInMillis() - 60 * 60_000L) {
            emb.add(Calendar.DAY_OF_MONTH, 1);              // embarque depois da meia-noite
        }
        long saida = Math.max(consulta.getTimeInMillis(),
                emb.getTimeInMillis() - caminhadaMin * 60_000L);
        return new Horarios(saida, saida - ANTECEDENCIA_MIN * 60_000L);
    }

    static String hhmm(long ms) {
        return new SimpleDateFormat("HH'h'mm", Locale.ROOT).format(ms);
    }

    static void agendar(Context c, long quando, String titulo, String texto) {
        criarCanal(c);
        Intent i = new Intent(c, LembreteReceiver.class)
                .putExtra("titulo", titulo)
                .putExtra("texto", texto);
        PendingIntent pi = PendingIntent.getBroadcast(c, CODIGO, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (alarmeExato(c)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
        } else {
            // Sem alarme exato o aviso pode atrasar; a janela limita o atraso
            am.setWindow(AlarmManager.RTC_WAKEUP, quando, 10 * 60_000L, pi);
        }
    }

    static boolean alarmeExato(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).canScheduleExactAlarms();
    }

    static void criarCanal(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel canal = new NotificationChannel(CANAL, "Lembretes de saída",
                NotificationManager.IMPORTANCE_HIGH);
        canal.setDescription("Aviso alguns minutos antes da hora de sair para o ponto");
        c.getSystemService(NotificationManager.class).createNotificationChannel(canal);
    }
}
