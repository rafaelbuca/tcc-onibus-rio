package br.uva.tcconibus;

import android.content.Context;
import android.content.res.Configuration;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * Tema claro ou escuro. Padrão: seguir o celular. A escolha fica salva só no
 * aparelho. O tema NÃO muda sozinho pela hora do dia: quem decide é a pessoa
 * (ou o próprio celular, se ela deixar em "Seguir o celular").
 */
final class Aparencia {
    private Aparencia() { }

    static final String SISTEMA = "sistema";
    static final String CLARO = "claro";
    static final String ESCURO = "escuro";

    private static final String PREFS = "config";
    private static final String CHAVE = "tema";

    static String escolhido(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CHAVE, SISTEMA);
    }

    /** Salva e aplica (as telas abertas se redesenham sozinhas com o novo tema). */
    static void escolher(Context c, String tema) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(CHAVE, tema).apply();
        aplicar(tema);
    }

    static void aplicar(String tema) {
        int modo;
        if (CLARO.equals(tema)) modo = AppCompatDelegate.MODE_NIGHT_NO;
        else if (ESCURO.equals(tema)) modo = AppCompatDelegate.MODE_NIGHT_YES;
        else modo = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        AppCompatDelegate.setDefaultNightMode(modo);
    }

    /** O tema em uso agora é o escuro? (usado para escurecer o mapa) */
    static boolean escuro(Context c) {
        int m = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return m == Configuration.UI_MODE_NIGHT_YES;
    }
}
