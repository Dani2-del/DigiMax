package com.Streaming.Streaming.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Al arrancar, crea los planes que falten en el catálogo. */
@Component
@ConditionalOnProperty(name = "app.streaming.seed-catalog", havingValue = "true", matchIfMissing = true)
public class CatalogoInicializador implements ApplicationRunner {

    private final CatalogoService catalogo;

    public CatalogoInicializador(CatalogoService catalogo) {
        this.catalogo = catalogo;
    }

    @Override
    public void run(ApplicationArguments args) {
        catalogo.sembrarCatalogoInicial();
    }
}
