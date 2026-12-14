package com.quant.finance.decision.telegram;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * A small PNG price chart for the bot: closes as a line, a strategy's position changes as triangles (▲ buy, ▼ sell,
 * ● exit), the newest close labelled. Drawn with Java2D, so it needs no display (Spring Boot runs headless).
 */
final class ChartImage {
    private ChartImage() {}

    static final int WIDTH = 960;
    static final int HEIGHT = 480;
    private static final int LEFT = 16;
    private static final int RIGHT = 90;
    private static final int TOP = 48;
    private static final int BOTTOM = 40;
    private static final Color BACKGROUND = new Color(0x14, 0x17, 0x1f);
    private static final Color GRID = new Color(0x2a, 0x2f, 0x3a);
    private static final Color TEXT = new Color(0xc9, 0xd1, 0xdc);
    private static final Color MUTED = new Color(0x7d, 0x87, 0x96);
    private static final Color LINE = new Color(0x5b, 0x9b, 0xf0);
    private static final Color BUY = new Color(0x2e, 0xc2, 0x7e);
    private static final Color SELL = new Color(0xef, 0x5b, 0x5b);
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.of("America/New_York"));

    /** A position change at bar {@code index}: BUY, SELL or EXIT. */
    record Marker(int index, String type) {}

    static byte[] render(String title, Instant[] times, double[] closes, List<Marker> markers) {
        if (closes.length < 2) {
            throw new IllegalArgumentException("Not enough bars to draw a chart");
        }
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D gfx = image.createGraphics();
        try {
            gfx.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            gfx.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            gfx.setColor(BACKGROUND);
            gfx.fillRect(0, 0, WIDTH, HEIGHT);

            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (double close : closes) {
                min = Math.min(min, close);
                max = Math.max(max, close);
            }
            double pad = (max - min) * 0.08 + 1e-9;
            min -= pad;
            max += pad;
            int plotWidth = WIDTH - LEFT - RIGHT;
            int plotHeight = HEIGHT - TOP - BOTTOM;

            gfx.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            for (int i = 0; i <= 4; i++) {
                double value = min + (max - min) * i / 4;
                int yPos = yOf(value, min, max, plotHeight);
                gfx.setColor(GRID);
                gfx.drawLine(LEFT, yPos, LEFT + plotWidth, yPos);
                gfx.setColor(MUTED);
                gfx.drawString(price(value), LEFT + plotWidth + 8, yPos + 4);
            }
            for (int i = 0; i <= 3; i++) {
                int index = (closes.length - 1) * i / 3;
                String label = TIME.format(times[index]);
                int xPos = xOf(index, closes.length, plotWidth);
                int width = gfx.getFontMetrics().stringWidth(label);
                gfx.drawString(
                        label, Math.max(LEFT, Math.min(xPos - width / 2, LEFT + plotWidth - width)), HEIGHT - 14);
            }

            Path2D.Double path = new Path2D.Double();
            for (int i = 0; i < closes.length; i++) {
                int xPos = xOf(i, closes.length, plotWidth);
                int yPos = yOf(closes[i], min, max, plotHeight);
                if (i == 0) {
                    path.moveTo(xPos, yPos);
                } else {
                    path.lineTo(xPos, yPos);
                }
            }
            gfx.setColor(LINE);
            gfx.setStroke(new BasicStroke(2f));
            gfx.draw(path);

            for (Marker marker : markers) {
                if (marker.index() < 0 || marker.index() >= closes.length) {
                    continue;
                }
                int xPos = xOf(marker.index(), closes.length, plotWidth);
                int yPos = yOf(closes[marker.index()], min, max, plotHeight);
                switch (marker.type()) {
                    case "BUY" -> {
                        gfx.setColor(BUY);
                        gfx.fillPolygon(new Polygon(
                                new int[] {xPos - 7, xPos + 7, xPos}, new int[] {yPos + 16, yPos + 16, yPos + 4}, 3));
                    }
                    case "SELL" -> {
                        gfx.setColor(SELL);
                        gfx.fillPolygon(new Polygon(
                                new int[] {xPos - 7, xPos + 7, xPos}, new int[] {yPos - 16, yPos - 16, yPos - 4}, 3));
                    }
                    default -> {
                        gfx.setColor(MUTED);
                        gfx.fillOval(xPos - 5, yPos - 5, 10, 10);
                    }
                }
            }

            double last = closes[closes.length - 1];
            int lastY = yOf(last, min, max, plotHeight);
            gfx.setColor(LINE);
            gfx.fillRoundRect(LEFT + plotWidth + 4, lastY - 10, RIGHT - 8, 20, 6, 6);
            gfx.setColor(Color.WHITE);
            gfx.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
            gfx.drawString(price(last), LEFT + plotWidth + 10, lastY + 4);

            gfx.setColor(TEXT);
            gfx.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            gfx.drawString(title, LEFT, 28);
            gfx.setColor(MUTED);
            gfx.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            gfx.drawString("times New York · ▲ buy ▼ sell ● exit", WIDTH - RIGHT - 230, 28);
        } finally {
            gfx.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int xOf(int index, int count, int plotWidth) {
        return LEFT + (int) Math.round((double) index * plotWidth / Math.max(1, count - 1));
    }

    private static int yOf(double value, double min, double max, int plotHeight) {
        return TOP + (int) Math.round((max - value) / (max - min) * plotHeight);
    }

    private static String price(double value) {
        return String.format(Locale.ROOT, value >= 100 ? "%.2f" : "%.4f", value);
    }
}
