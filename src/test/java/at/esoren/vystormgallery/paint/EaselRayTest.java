package at.esoren.vystormgallery.paint;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EaselRayTest {
    /**
     * Hand-computed cases: frame in block (0, 64, 0); the eye 2 blocks in front of the map; aim at a world point on the
     * map plane 0.01 blocks inside a corner of the block as the viewer sees it. Expected pixel: (1, 1) is the map's
     * top-left, (126, 1) its top-right; a clockwise turn by 90 degrees puts the map's top-left at the seen top-right.
     */
    static Stream<Arguments> corners() {
        double v = EaselRay.VISIBLE_OFFSET;
        return Stream.of(
                // face, rotation, aim x, y, z, expected pixel x, y
                Arguments.of("SOUTH", 0, 0.01, 64.99, v, 1, 1),        // viewer looks north: +x is right
                Arguments.of("SOUTH", 0, 0.99, 64.99, v, 126, 1),
                Arguments.of("SOUTH", 0, 0.01, 64.01, v, 1, 126),
                Arguments.of("NORTH", 0, 0.99, 64.99, 1 - v, 1, 1),    // viewer looks south: -x is right
                Arguments.of("WEST", 0, 1 - v, 64.99, 0.01, 1, 1),     // viewer looks east: +z is right
                Arguments.of("EAST", 0, v, 64.99, 0.99, 1, 1),         // viewer looks west: -z is right
                Arguments.of("UP", 0, 0.01, 64 + v, 0.01, 1, 1),       // floor: the map's top points north
                Arguments.of("DOWN", 0, 0.01, 65 - v, 0.99, 1, 1),     // ceiling: the map's top points south
                Arguments.of("SOUTH", 1, 0.99, 64.99, v, 1, 1),        // turned once: map top-left at the seen top-right
                Arguments.of("SOUTH", 2, 0.99, 64.01, v, 1, 1),        // turned twice: at the seen bottom-right
                Arguments.of("SOUTH", 3, 0.01, 64.01, v, 1, 1),        // three times: at the seen bottom-left
                Arguments.of("SOUTH", 5, 0.99, 64.99, v, 1, 1),        // rotations 4-7 of a map are 0-3 again
                Arguments.of("SOUTH", 0, 0.5, 64.5, v, 64, 64));
    }

    @ParameterizedTest(name = "{0} rotation {1}")
    @MethodSource("corners")
    void givenAFrame_whenTheEyeAimsAtACorner_thenThePixelIsTheMapCornerAsTheClientDrawsIt(String face, int rotation, double ax, double ay, double az, int px, int py) {
        EaselRay.Face f = EaselRay.Face.valueOf(face);
        double ex = ax + f.nx * 2 + 0.3, ey = ay + f.ny * 2 + 0.2, ez = az + f.nz * 2 - 0.1; // an eye off-axis in front
        int pixel = EaselRay.pixel(ex, ey, ez, ax - ex, ay - ey, az - ez, new EaselRay.Frame(0, 64, 0, f, rotation, false), 6);
        assertEquals(EaselPen.point(px, py), pixel, "pixel " + EaselPen.x(pixel) + "," + EaselPen.y(pixel));
    }

    @Test
    void givenEveryFaceAndRotation_whenAimingAtEveryTenthPixel_thenTheRayGivesThatPixelBack() {
        List<String> failures = new ArrayList<>();
        for (EaselRay.Face f : EaselRay.Face.values()) for (int r = 0; r < 4; r++) for (boolean invisible : new boolean[]{false, true}) {
            EaselRay.Frame frame = new EaselRay.Frame(-3, 70, 12, f, r, invisible);
            for (int py = 0; py < 128; py += 9) for (int px = 0; px < 128; px += 7) {
                double[] point = world(frame, px + 0.5, py + 0.5);
                double ex = point[0] + f.nx * 3 + 0.7 * (f.nx == 0 ? 1 : 0), ey = point[1] + f.ny * 3 + 0.4, ez = point[2] + f.nz * 3 - 0.5 * (f.nz == 0 ? 1 : 0);
                int got = EaselRay.pixel(ex, ey, ez, point[0] - ex, point[1] - ey, point[2] - ez, frame, 8);
                if (got != EaselPen.point(px, py)) failures.add(f + " r" + r + " inv=" + invisible + " (" + px + "," + py + ") -> " + got);
            }
        }
        assertEquals(List.of(), failures);
    }

    @Test
    void givenARayFromBehindTooFarOrBeside_whenCast_thenItMisses() {
        EaselRay.Frame frame = new EaselRay.Frame(0, 64, 0, EaselRay.Face.SOUTH, 0, false);
        double z = EaselRay.VISIBLE_OFFSET;
        assertEquals(EaselPen.NONE, EaselRay.pixel(0.5, 64.5, -2, 0, 0, 1, frame, 6), "from behind");
        assertEquals(EaselPen.NONE, EaselRay.pixel(0.5, 64.5, 9, 0, 0, -1, frame, 6), "too far");
        assertNotEquals(EaselPen.NONE, EaselRay.pixel(0.5, 64.5, 5.9, 0, 0, -1, frame, 6), "within reach");
        assertEquals(EaselPen.NONE, EaselRay.pixel(1.5, 64.5, 2, 0, 0, -1, frame, 6), "beside the block");
        assertEquals(EaselPen.NONE, EaselRay.pixel(0.5, 64.5, 2, 1, 0, 0, frame, 6), "parallel");
        assertEquals(EaselPen.NONE, EaselRay.pixel(0.5, 64.5, z + 1, 0, 0, 1, frame, 6), "looking away");
    }

    @Test
    void givenYawAndPitch_whenTurnedIntoADirection_thenItMatchesMinecraft() {
        double[] south = EaselRay.direction(0, 0), west = EaselRay.direction(90, 0), down = EaselRay.direction(0, 90);
        assertArrayEquals(new double[]{0, 0, 1}, south, 1e-9);
        assertArrayEquals(new double[]{-1, 0, 0}, west, 1e-9);
        assertArrayEquals(new double[]{0, -1, 0}, down, 1e-9);
    }

    /** Forward model: map pixel coordinates (fractional) to the world point on the map plane. */
    static double[] world(EaselRay.Frame frame, double px, double py) {
        EaselRay.Face f = frame.face();
        double mx = px / 128 - 0.5, my = py / 128 - 0.5, s, u;
        switch (frame.rotation() % 4) {
            case 1 -> { u = -mx; s = -my; }
            case 2 -> { s = -mx; u = my; }
            case 3 -> { u = mx; s = my; }
            default -> { s = mx; u = -my; }
        }
        double offset = (frame.invisible() ? EaselRay.INVISIBLE_OFFSET : EaselRay.VISIBLE_OFFSET) - 0.5;
        return new double[]{frame.blockX() + 0.5 + f.nx * offset + s * f.rx + u * f.ux,
                frame.blockY() + 0.5 + f.ny * offset + s * f.ry + u * f.uy,
                frame.blockZ() + 0.5 + f.nz * offset + s * f.rz + u * f.uz};
    }
}
