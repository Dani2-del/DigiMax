package com.Streaming.Streaming.service;

import java.io.IOException;
import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;

import com.Streaming.Streaming.model.CompraStreaming;

/** Genera el reporte Excel (.xlsx) de compras de Streaming con las columnas elegidas. */
@Service
public class StreamingExcelReportService {

    private static final DateTimeFormatter FECHA_HORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private static final Map<String, String> ESTADOS = Map.of(
            CompraStreaming.STATUS_PROCESSING, "Procesando",
            CompraStreaming.STATUS_PAYMENT_PENDING, "Pago pendiente",
            CompraStreaming.STATUS_PAID, "Pagada",
            CompraStreaming.STATUS_ACTIVATED, "Activada",
            CompraStreaming.STATUS_REJECTED, "Rechazada");

    private static final Map<String, String> CORREOS = Map.of(
            CompraStreaming.MAIL_PENDING, "Pendiente",
            CompraStreaming.MAIL_SENT, "Enviado",
            CompraStreaming.MAIL_FAILED, "Fallido");

    public void writeReport(Iterator<CompraStreaming> compras, List<ReportColumn> columns, OutputStream output)
            throws IOException {
        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException("Selecciona al menos una columna para el reporte.");
        }
        SXSSFWorkbook workbook = new SXSSFWorkbook(100);
        workbook.setCompressTempFiles(true);
        try (workbook) {
            Sheet sheet = workbook.createSheet("Compras");
            sheet.createFreezePane(0, 1);
            CellStyle headerStyle = createHeaderStyle(workbook);
            Row header = sheet.createRow(0);
            for (int column = 0; column < columns.size(); column++) {
                header.createCell(column).setCellValue(columns.get(column).header);
                header.getCell(column).setCellStyle(headerStyle);
            }
            int rowNumber = 1;
            while (compras.hasNext()) {
                CompraStreaming compra = compras.next();
                Row row = sheet.createRow(rowNumber++);
                for (int column = 0; column < columns.size(); column++) {
                    Object value = columns.get(column).value(compra);
                    if (value instanceof Number number) {
                        row.createCell(column).setCellValue(number.doubleValue());
                    } else {
                        row.createCell(column).setCellValue(value == null ? "" : value.toString());
                    }
                }
            }
            for (int column = 0; column < columns.size(); column++) {
                sheet.setColumnWidth(column, columns.get(column).width * 256);
            }
            workbook.write(output);
        } finally {
            workbook.dispose();
        }
    }

    public enum ReportColumn {
        OPERATION("operacion", "Operación", 38, CompraStreaming::getOperacionId),
        CLIENT("cliente", "Cliente", 26, CompraStreaming::getNombreCliente),
        EMAIL("correo", "Correo", 30, CompraStreaming::getCorreo),
        PLATFORM("plataforma", "Plataforma", 22, compra -> compra.getPlataforma() == null
                ? null : compra.getPlataforma().getNombre()),
        PLAN("plan", "Plan", 26, CompraStreaming::getPlanNombre),
        BILLING("cobro", "Cobro", 12, compra -> compra.getDuracionDias() >= 365 ? "Anual" : "Mensual"),
        AMOUNT("monto", "Monto (COP)", 16, compra -> compra.getMonto() == null
                ? null : compra.getMonto().doubleValue()),
        STATUS("estado", "Estado", 18, compra -> ESTADOS.getOrDefault(compra.getEstado(), compra.getEstado())),
        MAIL("estadoCorreo", "Correo del código", 18, compra -> compra.getEstadoCorreo() == null
                ? null : CORREOS.getOrDefault(compra.getEstadoCorreo(), compra.getEstadoCorreo())),
        DATE("fecha", "Fecha de compra", 22, compra -> formato(compra.getFecha())),
        ACTIVATED("activada", "Fecha de activación", 22, compra -> formato(compra.getActivadaEn())),
        EXPIRES("vence", "Vence", 22, compra -> formato(compra.getVenceEn()));

        private final String key;
        private final String header;
        private final int width;
        private final Function<CompraStreaming, Object> valueProvider;

        ReportColumn(String key, String header, int width, Function<CompraStreaming, Object> valueProvider) {
            this.key = key;
            this.header = header;
            this.width = width;
            this.valueProvider = valueProvider;
        }

        private Object value(CompraStreaming compra) {
            return valueProvider.apply(compra);
        }

        /** Convierte las claves del formulario en columnas, conservando el orden del reporte. */
        public static List<ReportColumn> fromKeys(List<String> keys) {
            if (keys == null || keys.isEmpty()) {
                return List.of();
            }
            List<ReportColumn> selected = new ArrayList<>();
            for (ReportColumn column : values()) {
                if (keys.contains(column.key)) {
                    selected.add(column);
                }
            }
            return List.copyOf(selected);
        }

        private static String formato(java.time.LocalDateTime fecha) {
            return fecha == null ? null : fecha.format(FECHA_HORA);
        }
    }

    private static CellStyle createHeaderStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.ROYAL_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }
}
