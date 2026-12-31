package com.Juegos.Juegos.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import com.Juegos.Juegos.model.CategoriaJuego;
import com.Juegos.Juegos.model.CompraJuego;
import com.Juegos.Juegos.model.PlataformaJuego;
import com.Juegos.Juegos.model.TarjetaJuego;
import com.Juegos.Juegos.repository.CompraJuegoRepository;

@Service
public class ReporteComprasJuegosExcelService {
    private final CompraJuegoRepository compras;
    private final CatalogoJuegosService catalogo;

    public ReporteComprasJuegosExcelService(CompraJuegoRepository compras, CatalogoJuegosService catalogo) {
        this.compras = compras;
        this.catalogo = catalogo;
    }

    public byte[] generar(PlataformaJuego plataforma, String juego, CategoriaJuego categoria) {
        Map<String, CategoriaJuego> categoriaPorProducto = catalogo.todas().stream()
                .filter(producto -> producto.getCategoria() != null)
                .collect(Collectors.toMap(TarjetaJuego::getId, TarjetaJuego::getCategoria, (primera, ignorada) -> primera));
        List<CompraJuego> filas = compras.findAll().stream()
                .filter(compra -> plataforma == null || plataforma == compra.getPlataforma())
                .filter(compra -> juego == null || juego.isBlank() || juego.equals(compra.getTarjetaNombre()))
                .filter(compra -> categoria == null || categoria == categoria(compra, categoriaPorProducto))
                .sorted(Comparator.comparing(CompraJuego::getFecha, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Compras de juegos");
            var header = sheet.createRow(0);
            String[] columnas = {"Operación", "Fecha", "Usuario", "Correo", "Juego / producto", "Tipo", "Plataforma",
                    "Categoría", "Región", "Precio COP", "Estado", "Estado de pago"};
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var font = workbook.createFont();
            font.setColor(IndexedColors.WHITE.getIndex());
            font.setBold(true);
            headerStyle.setFont(font);
            for (int i = 0; i < columnas.length; i++) {
                var cell = header.createCell(i);
                cell.setCellValue(columnas[i]);
                cell.setCellStyle(headerStyle);
            }
            int rowIndex = 1;
            for (CompraJuego compra : filas) {
                var row = sheet.createRow(rowIndex++);
                row.createCell(0).setCellValue(valor(compra.getOperacionId()));
                if (compra.getFecha() != null) row.createCell(1).setCellValue(compra.getFecha().toString());
                row.createCell(2).setCellValue(valor(compra.getUsuarioId()));
                row.createCell(3).setCellValue(valor(compra.getCorreo()));
                row.createCell(4).setCellValue(valor(compra.getTarjetaNombre()));
                row.createCell(5).setCellValue(compra.getTipoProducto() == null ? "" : compra.getTipoProducto().getNombre());
                row.createCell(6).setCellValue(compra.getPlataforma() == null ? "" : compra.getPlataforma().getNombre());
                CategoriaJuego categoriaCompra = categoria(compra, categoriaPorProducto);
                row.createCell(7).setCellValue(categoriaCompra == null ? "" : categoriaCompra.getNombre());
                row.createCell(8).setCellValue(valor(compra.getRegion()));
                if (compra.getMonto() != null) row.createCell(9).setCellValue(compra.getMonto().doubleValue());
                row.createCell(10).setCellValue(valor(compra.getEstado()));
                row.createCell(11).setCellValue(valor(compra.getEstadoPago()));
            }
            int[] widths = {25, 22, 22, 32, 38, 22, 20, 18, 14, 16, 20, 20};
            for (int i = 0; i < widths.length; i++) sheet.setColumnWidth(i, widths[i] * 256);
            sheet.createFreezePane(0, 1);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("No se pudo crear el reporte Excel de compras.", exception);
        }
    }

    private String valor(String texto) { return texto == null ? "" : texto; }

    private CategoriaJuego categoria(CompraJuego compra, Map<String, CategoriaJuego> categoriaPorProducto) {
        return compra.getCategoria() != null ? compra.getCategoria() : categoriaPorProducto.get(compra.getTarjetaId());
    }
}
