package br.uva.tcconibus;

import android.app.Application;

/** Aplica o tema escolhido (claro, escuro ou seguir o celular) antes da primeira tela. */
public class SinalApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Aparencia.aplicar(Aparencia.escolhido(this));
    }
}
