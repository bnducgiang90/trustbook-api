package org.klkt.klktaccouting.web.export;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** The controller owns the stream. A request never shares a ZIP writer with another export. */
@Component
@RequestScope
public class BookArchive {
    private ZipOutputStream zip;

    public void open(OutputStream output) {
        zip = new ZipOutputStream(output);
    }

    public void entry(String table) throws IOException {
        zip.putNextEntry(new ZipEntry(table + ".ndjson"));
    }

    public void write(JsonNode rows) throws IOException {
        for (var row : rows) {
            zip.write(row.required("line").asText().getBytes(StandardCharsets.UTF_8));
            zip.write(10);
        }
    }

    public void manifest(JsonNode manifest) throws IOException {
        zip.putNextEntry(new ZipEntry("manifest.json"));
        zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
        zip.write(10);
    }

    public void close() throws IOException {
        if (zip != null) zip.close();
    }
}
