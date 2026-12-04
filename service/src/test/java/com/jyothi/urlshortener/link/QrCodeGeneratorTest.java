package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QrCodeGeneratorTest {

    private static final String URL = "http://localhost:8080/Ab3dE9x";

    private final QrCodeGenerator generator = new QrCodeGenerator();

    @Test
    void producesAPng() throws Exception {
        byte[] png = generator.png(URL, 256);

        assertThat(Arrays.copyOf(png, QrCodes.PNG_SIGNATURE.length)).isEqualTo(QrCodes.PNG_SIGNATURE);
        assertThat(QrCodes.read(png)).isNotNull();
    }

    @ParameterizedTest(name = "{0} px")
    @ValueSource(ints = {64, 65, 100, 256, 512, 777, 1024})
    void imageIsExactlySizeBySizeAndDecodesToContent(int size) throws Exception {
        BufferedImage image = QrCodes.read(generator.png(URL, size));

        assertThat(image.getWidth()).isEqualTo(size);
        assertThat(image.getHeight()).isEqualTo(size);
        assertThat(QrCodes.decode(image)).isEqualTo(URL);
    }

    @Test
    void realisticLongBaseUrlStillFitsAtMinimumSize() throws Exception {
        String url = "https://links.some-company-with-a-long-name.example.com/s/Ab3dE9x";
        BufferedImage image = QrCodes.read(generator.png(url, 64));

        assertThat(image.getWidth()).isEqualTo(64);
        assertThat(image.getHeight()).isEqualTo(64);
        assertThat(QrCodes.decode(image)).isEqualTo(url);
    }

    @Test
    void isDeterministic() {
        assertThat(generator.png(URL, 128)).isEqualTo(generator.png(URL, 128));
    }

    @Test
    void differentContentGivesDifferentImage() throws Exception {
        assertThat(QrCodes.decode(QrCodes.read(generator.png("http://localhost:8080/Zz9yY8x", 128))))
                .isEqualTo("http://localhost:8080/Zz9yY8x");
        assertThat(generator.png("http://localhost:8080/Zz9yY8x", 128)).isNotEqualTo(generator.png(URL, 128));
    }

    @Test
    void imageIsBlackAndWhite() throws Exception {
        BufferedImage image = QrCodes.read(generator.png(URL, 256));

        assertThat(image.getRGB(0, 0) & 0xFFFFFF).as("quiet zone is white").isEqualTo(0xFFFFFF);
        boolean hasBlack = false;
        for (int y = 0; y < image.getHeight() && !hasBlack; y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y) & 0xFFFFFF;
                assertThat(rgb).isIn(0x000000, 0xFFFFFF);
                if (rgb == 0) {
                    hasBlack = true;
                    break;
                }
            }
        }
        assertThat(hasBlack).isTrue();
    }
}
