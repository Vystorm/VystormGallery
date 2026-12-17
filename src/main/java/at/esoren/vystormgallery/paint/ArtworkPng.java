package at.esoren.vystormgallery.paint;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Artwork pixels as an 8-bit indexed PNG whose palette is the map palette: the file stores the palette index of each
 * pixel exactly, any image viewer shows the picture, and admins can back it up like any image. A PNG saved again by an
 * image editor (other palette order or true colour) is read by colour and each pixel mapped to the nearest map colour.
 * <p>
 * Pure encoding and decoding without shared state; any thread (the store calls it on its background writer).
 */
final class ArtworkPng {
    private ArtworkPng() {}

    static byte[] write(byte[] pixels, PaintPalette palette) throws IOException {
        if (pixels.length != PaintCanvas.PIXELS) throw new IOException("artwork needs " + PaintCanvas.PIXELS + " pixels");
        BufferedImage image = new BufferedImage(PaintCanvas.SIZE, PaintCanvas.SIZE, BufferedImage.TYPE_BYTE_INDEXED, model(palette));
        image.getRaster().setDataElements(0, 0, PaintCanvas.SIZE, PaintCanvas.SIZE, pixels.clone());
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        try (javax.imageio.stream.MemoryCacheImageOutputStream stream = new javax.imageio.stream.MemoryCacheImageOutputStream(out)) {
            if (!ImageIO.write(image, "png", stream)) throw new IOException("No PNG writer available");
        }
        return out.toByteArray();
    }

    /** The palette indices of a stored artwork (128x128, row by row); an IOException for anything else. */
    static byte[] read(byte[] png, PaintPalette palette) throws IOException {
        // ImageIO.read closes the stream itself; memory cache, no temp file
        BufferedImage image = ImageIO.read(new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(png)));
        if (image == null) throw new IOException("not an image");
        if (image.getWidth() != PaintCanvas.SIZE || image.getHeight() != PaintCanvas.SIZE)
            throw new IOException("image is " + image.getWidth() + "x" + image.getHeight() + ", not 128x128");
        byte[] pixels = new byte[PaintCanvas.PIXELS];
        if (image.getColorModel() instanceof IndexColorModel indexed && image.getType() == BufferedImage.TYPE_BYTE_INDEXED && samePalette(indexed, palette)) {
            image.getRaster().getDataElements(0, 0, PaintCanvas.SIZE, PaintCanvas.SIZE, pixels);
            for (int i = 0; i < pixels.length; i++) if (!PaintPalette.valid(pixels[i])) pixels[i] = PaintPalette.WHITE;
            return pixels;
        }
        for (int i = 0; i < pixels.length; i++) {
            int argb = image.getRGB(i % PaintCanvas.SIZE, i / PaintCanvas.SIZE);
            pixels[i] = (argb >>> 24) < 128 ? PaintPalette.WHITE : palette.nearest(argb & 0xFFFFFF);
        }
        return pixels;
    }

    /** A plain RGB picture of the artwork for a thumbnail or export. */
    static int[] rgb(byte[] pixels, PaintPalette palette) {
        int[] out = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) out[i] = palette.rgb(pixels[i]);
        return out;
    }

    private static IndexColorModel model(PaintPalette palette) {
        byte[] r = new byte[256], g = new byte[256], b = new byte[256], a = new byte[256];
        for (int i = 0; i < 256; i++) {
            boolean visible = PaintPalette.valid((byte) i);
            int c = visible ? palette.rgb((byte) i) : 0;
            r[i] = (byte) (c >> 16); g[i] = (byte) (c >> 8); b[i] = (byte) c; a[i] = (byte) (visible ? 255 : 0);
        }
        return new IndexColorModel(8, 256, r, g, b, a);
    }

    private static boolean samePalette(IndexColorModel model, PaintPalette palette) {
        if (model.getMapSize() <= PaintPalette.LAST) return false;
        for (int i = PaintPalette.FIRST; i <= PaintPalette.LAST; i++)
            if ((model.getRGB(i) & 0xFFFFFF) != palette.rgb((byte) i) || model.getAlpha(i) != 255) return false;
        return true;
    }
}
