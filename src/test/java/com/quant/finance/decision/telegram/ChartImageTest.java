package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ChartImageTest {

    @Test
    void drawsAPngOfTheGivenSize() throws Exception {
        Instant[] times = new Instant[50];
        double[] closes = new double[50];
        for (int i = 0; i < 50; i++) {
            times[i] = Instant.parse("2026-12-07T14:30:00Z").plusSeconds(900L * i);
            closes[i] = 100 + Math.sin(i / 5.0) * 3;
        }

        byte[] png = ChartImage.render(
                "AAPL · 15 Min · rsi",
                times,
                closes,
                List.of(
                        new ChartImage.Marker(10, "BUY"),
                        new ChartImage.Marker(30, "SELL"),
                        new ChartImage.Marker(99, "EXIT")));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(image.getWidth()).isEqualTo(ChartImage.WIDTH);
        assertThat(image.getHeight()).isEqualTo(ChartImage.HEIGHT);
    }

    @Test
    void needsAtLeastTwoBars() {
        assertThatThrownBy(() -> ChartImage.render("x", new Instant[] {Instant.EPOCH}, new double[] {1}, List.of()))
                .hasMessageContaining("Not enough bars");
    }
}
