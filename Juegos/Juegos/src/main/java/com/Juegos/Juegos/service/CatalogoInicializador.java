package com.Juegos.Juegos.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.juegos.seed-catalog", havingValue = "true", matchIfMissing = true)
public class CatalogoInicializador implements ApplicationRunner {
    private final CatalogoJuegosService catalogo;
    public CatalogoInicializador(CatalogoJuegosService catalogo) { this.catalogo = catalogo; }
    @Override public void run(ApplicationArguments args) { catalogo.sembrarCatalogo(); }
}
