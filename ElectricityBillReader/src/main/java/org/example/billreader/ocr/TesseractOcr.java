package org.example.billreader.ocr;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Reads the text of a bill image with the Tesseract OCR command-line tool. The image is converted
 * to grayscale and small images are upscaled first, which improves Tesseract's accuracy on bills.
 */
@Component
public class TesseractOcr {

    private static final Logger log = LoggerFactory.getLogger(TesseractOcr.class);

    /** Images narrower than this are upscaled before OCR; Tesseract reads small print poorly. */
    private static final int MIN_WIDTH = 2000;

    // Personal details that are easy to spot reliably; removed before the text reaches the AI.
    private static final Pattern CNIC = Pattern.compile("\\b\\d{5}-\\d{7}-\\d\\b");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(\\+92|0092|0)3\\d{2}[- ]?\\d{7}(?!\\d)");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n+");

    private final OcrProperties config;

    public TesseractOcr(OcrProperties config) {
        this.config = config;
    }

    public boolean enabled() {
        return config.enabled();
    }

    /**
     * Returns the bill's text with obvious personal details (CNIC, email, mobile numbers) redacted.
     *
     * @throws OcrException if Tesseract is missing, fails, times out or finds no text
     */
    public String read(byte[] imageBytes) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("bill-ocr");
            Path image = dir.resolve("bill.png");
            Files.write(image, prepare(imageBytes));
            Path out = dir.resolve("out.txt");
            Path err = dir.resolve("err.txt");

            Process process = startTesseract(image, out, err);
            if (!process.waitFor(config.timeoutSeconds(), TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new OcrException("Tesseract took longer than " + config.timeoutSeconds() + " seconds.");
            }
            if (process.exitValue() != 0) {
                throw new OcrException("Tesseract failed: " + Files.readString(err, StandardCharsets.UTF_8).strip());
            }
            String text = clean(Files.readString(out, StandardCharsets.UTF_8));
            if (text.isBlank()) throw new OcrException("No text could be read from the image.");
            return text;
        } catch (IOException e) {
            throw new OcrException("Could not run OCR: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OcrException("OCR was interrupted.", e);
        } finally {
            deleteQuietly(dir);
        }
    }

    private Process startTesseract(Path image, Path out, Path err) throws IOException {
        List<String> cmd = List.of(config.command(), image.toString(), "stdout",
                "-l", config.language(), "--psm", String.valueOf(config.psm()));
        try {
            return new ProcessBuilder(cmd)
                    .redirectOutput(out.toFile())
                    .redirectError(err.toFile())
                    .start();
        } catch (IOException e) {
            throw new OcrException("Tesseract is not installed or ocr.command ('" + config.command()
                    + "') is wrong: " + e.getMessage(), e);
        }
    }

    /** Grayscale, and upscale small images. Formats ImageIO can't read (e.g. WebP) are passed as-is. */
    static byte[] prepare(byte[] bytes) throws IOException {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
        if (src == null) return bytes;
        double scale = src.getWidth() < MIN_WIDTH ? Math.min(3.0, (double) MIN_WIDTH / src.getWidth()) : 1.0;
        int w = (int) Math.round(src.getWidth() * scale);
        int h = (int) Math.round(src.getHeight() * scale);
        BufferedImage gray = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        var png = new java.io.ByteArrayOutputStream();
        ImageIO.write(gray, "png", png);
        return png.toByteArray();
    }

    static String clean(String text) {
        String s = CNIC.matcher(text).replaceAll("[redacted]");
        s = EMAIL.matcher(s).replaceAll("[redacted]");
        s = MOBILE.matcher(s).replaceAll("[redacted]");
        return BLANK_LINES.matcher(s.replace("\r", "")).replaceAll("\n").strip();
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) return;
        try (var files = Files.walk(dir)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            log.debug("Could not delete OCR temp dir {}", dir, e);
        }
    }
}
