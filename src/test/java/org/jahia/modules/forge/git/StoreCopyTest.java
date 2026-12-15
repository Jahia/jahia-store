package org.jahia.modules.forge.git;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StoreCopyTest {

    private static byte[] archive(String meta) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("meta.properties"));
            zip.write(meta.getBytes(StandardCharsets.ISO_8859_1));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    @Test
    void anArchiveWhoseDateIsNotANumberIsNotACopy() throws IOException {
        byte[] archive = archive("url=https://git.example.com/m\nbranch=main\ntipDate=yesterday\n");

        assertThatThrownBy(() -> StoreCopy.fromBytes(archive)).isInstanceOf(IOException.class)
                .hasMessageContaining("Not a copy of the store data of a repository");
    }

    @Test
    void anArchiveWithoutItsDateIsNotACopy() throws IOException {
        byte[] archive = archive("url=https://git.example.com/m\nbranch=main\n");

        assertThatThrownBy(() -> StoreCopy.fromBytes(archive)).isInstanceOf(IOException.class)
                .hasMessageContaining("Not a copy of the store data of a repository");
    }
}
