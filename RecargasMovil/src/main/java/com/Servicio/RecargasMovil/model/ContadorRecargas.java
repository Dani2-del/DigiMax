package com.Servicio.RecargasMovil.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "recargas_movil_contadores")
public class ContadorRecargas {

    public static final String ID_TRANSACCIONES = "transacciones";

    @Id
    private String id;
    private long valor;

    public ContadorRecargas() { }

    public ContadorRecargas(String id, long valor) {
        this.id = id;
        this.valor = valor;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public long getValor() { return valor; }
    public void setValor(long valor) { this.valor = valor; }
}
