package br.uva.tcconibus;

import android.content.Context;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;

import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;

import java.io.File;

/** Configuração comum do mapa (osmdroid / OpenStreetMap). */
final class Mapa {
    private Mapa() { }

    static final GeoPoint CENTRO_RIO = new GeoPoint(-22.93, -43.30);

    /**
     * Mapa escuro a partir do mapa claro do OpenStreetMap: inverte o brilho e
     * gira o matiz 180 graus (assim a água continua azul e os parques verdes),
     * depois escurece um pouco para combinar com o fundo azul-noite do app.
     */
    static ColorMatrixColorFilter filtroNoturno() {
        ColorMatrix inverte = new ColorMatrix(new float[]{
                -1, 0, 0, 0, 255,
                0, -1, 0, 0, 255,
                0, 0, -1, 0, 255,
                0, 0, 0, 1, 0});
        ColorMatrix matiz180 = new ColorMatrix(new float[]{
                -0.574f, 1.430f, 0.144f, 0, 0,
                0.426f, 0.430f, 0.144f, 0, 0,
                0.426f, 1.430f, -0.856f, 0, 0,
                0, 0, 0, 1, 0});
        ColorMatrix escurece = new ColorMatrix();
        escurece.setScale(0.8f, 0.85f, 0.95f, 1f);
        inverte.postConcat(matiz180);
        inverte.postConcat(escurece);
        return new ColorMatrixColorFilter(inverte);
    }

    /** Chamar antes de setContentView em toda tela com mapa. */
    static void configurar(Context c) {
        IConfigurationProvider cfg = Configuration.getInstance();
        // O servidor de mapas do OpenStreetMap exige identificar o aplicativo
        cfg.setUserAgentValue(c.getPackageName());
        // Cache dos pedaços do mapa na pasta privada do app (sem pedir permissão)
        File base = new File(c.getCacheDir(), "osmdroid");
        cfg.setOsmdroidBasePath(base);
        cfg.setOsmdroidTileCache(new File(base, "tiles"));
    }

    static void preparar(MapView mapa) {
        mapa.setTileSource(TileSourceFactory.MAPNIK);
        if (Aparencia.escuro(mapa.getContext())) {
            mapa.getOverlayManager().getTilesOverlay().setColorFilter(filtroNoturno());
        }
        mapa.setMultiTouchControls(true);
        // Sem os botões "−  +" do osmdroid (aparecem ao tocar e destoam do app);
        // o zoom é com dois dedos e pelo botão de enquadrar.
        mapa.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        mapa.getController().setZoom(11.0);
        mapa.getController().setCenter(CENTRO_RIO);
    }
}
