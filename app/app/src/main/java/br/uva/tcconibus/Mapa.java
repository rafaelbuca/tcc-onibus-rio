package br.uva.tcconibus;

import android.content.Context;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;

import java.io.File;

/** Configuração comum do mapa (osmdroid / OpenStreetMap). */
final class Mapa {
    private Mapa() { }

    static final GeoPoint CENTRO_RIO = new GeoPoint(-22.93, -43.30);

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
        mapa.setMultiTouchControls(true);
        mapa.getController().setZoom(11.0);
        mapa.getController().setCenter(CENTRO_RIO);
    }
}
