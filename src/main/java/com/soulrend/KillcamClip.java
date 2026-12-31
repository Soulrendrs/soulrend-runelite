package com.soulrend;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * One recorded fight in the format the website plays back (bingo/killcam.py, static/killcam.js).
 *
 * <p>"SKC1", the length of a JSON header, the header, then the shapes as 16-bit little-endian numbers,
 * all gzipped. Moving things keep one mesh (faces and colours) and many poses (corner positions), so a
 * fight of minutes stays small. Times are client cycles of 20 ms; positions count from the boss's first spot.
 *
 * <p>Knows nothing about RuneLite. Fill it on one thread, then hand it over to encode.
 */
final class KillcamClip {
    static final int MAX_CYCLES = 30_000; // Ten minutes: of a longer fight the last part is kept.
    static final int SHORTEST = 1500; // Half a minute.
    static final int MAX_BYTES = 3 * 1024 * 1024;
    static final int MAX_MESHES = 600, MAX_POSES = 1200, MAX_CORNERS = 65_535;
    /** Corners in all poses together: 12 MB before compression. */
    static final int MAX_TOTAL_CORNERS = 2_000_000;
    static final int MAX_PICTURES = 64, MAX_HITS = 3000;
    /** A long fight leaves this much room for the death at the end of it. */
    static final int MAX_FIGHT_POSES = 1000, MAX_FIGHT_CORNERS = 1_600_000;

    /** One of the game's textures: square, 16 bits a pixel (0 is see-through), and how far it slides each cycle. */
    static final class Picture {
        final int size, slideX, slideY;
        final short[] pixels;

        Picture(int size, int slideX, int slideY, short[] pixels) {
            this.size = size;
            this.slideX = slideX;
            this.slideY = slideY;
            this.pixels = pixels;
        }
    }

    static final class Mesh {
        final int corners;
        final int[] faces, colors;
        final byte[] alpha;
        /** The picture on each face or -1, and where its three corners are in it (1024 is the whole picture); null without any. */
        final int[] wears;
        final short[] spots;

        /** Three corner numbers and three HSL colours per face; alpha is null for a solid shape. */
        Mesh(int corners, int[] faces, int[] colors, byte[] alpha) { this(corners, faces, colors, alpha, null, null); }

        Mesh(int corners, int[] faces, int[] colors, byte[] alpha, int[] wears, short[] spots) {
            this.wears = wears;
            this.spots = spots;
            this.corners = corners;
            this.faces = faces;
            this.colors = colors;
            this.alpha = alpha;
        }
    }

    /** One player, NPC or projectile. */
    static final class Actor {
        final String kind;
        final int npc, size;
        final String name;
        /** time, x, height, y, orientation. */
        final Track move = new Track(5);
        /** time, pose. */
        final Track pose = new Track(2);
        /** time, hitpoints left, out of. */
        final Track health = new Track(3);
        /** time, the prayer above a monster's head or -1. */
        final Track over = new Track(2);
        boolean boss;
        int from, to;

        Actor(String kind, int npc, int size, String name, int from) {
            this.kind = kind;
            this.npc = npc;
            this.size = size;
            this.name = name;
            this.from = to = from;
        }
    }

    /** What the side panel looked like: which tab, how big, its pictures and its words, by their place in it. */
    static final class Page {
        final int tab, width, height;
        /** The game's number of a picture, or -1 and lower for an item slot; then x, y, width and height. */
        final List<Integer> pictures;
        /** x, y, width, height, colour, text. */
        final List<Object> words;

        Page(int tab, int width, int height, List<Integer> pictures, List<Object> words) {
            this.tab = tab;
            this.width = width;
            this.height = height;
            this.pictures = List.copyOf(pictures);
            this.words = List.copyOf(words);
        }

        List<Object> row() { return List.of(tab, width, height, pictures, words); }
    }

    /** Rows of numbers that start with a time; a row equal to the last one is not kept. */
    static final class Track {
        final int width;
        private int[] rows = new int[64];
        private int used;

        Track(int width) { this.width = width; }

        boolean add(int... row) {
            if (row.length != width) throw new IllegalArgumentException("Wrong row");
            if (same(row)) return false;
            if (used + width > rows.length) rows = Arrays.copyOf(rows, rows.length * 2);
            System.arraycopy(row, 0, rows, used, width);
            used += width;
            return true;
        }

        /** Whether the last row says the same, whatever its time. */
        boolean same(int... row) {
            return used > 0 && Arrays.equals(rows, used - width + 1, used, row, 1, width);
        }

        int lastTime() { return used == 0 ? Integer.MIN_VALUE : rows[used - width]; }

        /** Repeats the last row at a later time, so a thing that stood still does not drift to its next spot. */
        void hold(int time) {
            if (used == 0 || time <= lastTime()) return;
            int[] row = Arrays.copyOfRange(rows, used - width, used);
            row[0] = time;
            if (used + width > rows.length) rows = Arrays.copyOf(rows, rows.length * 2);
            System.arraycopy(row, 0, rows, used, width);
            used += width;
        }

        /** The rows from a time on, that time counted as zero, with the row in force at that time first. */
        int[] from(int start) {
            int first = 0;
            while (first + width < used && rows[first + width] <= start) first += width;
            int[] result = Arrays.copyOfRange(rows, first, used);
            for (int i = 0; i < result.length; i += width) result[i] = Math.max(0, result[i] - start);
            return result;
        }
    }

    final List<Mesh> meshes = new ArrayList<>();
    final List<short[]> poses = new ArrayList<>();
    final List<Integer> poseMesh = new ArrayList<>();
    final List<Picture> pictures = new ArrayList<>();
    final List<Actor> actors = new ArrayList<>();
    /** time, actor, amount, hitsplat type. */
    final List<int[]> hits = new ArrayList<>();
    /** time, hitpoints, full hitpoints, prayer, full prayer, special attack, overhead icon. */
    final Track you = new Track(7);
    static final int MAX_PAGES = 400;
    /** What the player saw and did, see KillcamScreen. time, x, height, y, yaw, pitch, zoom of their camera. */
    final Track camera = new Track(7);
    /** time, width, height of the part of the screen with the fight. */
    final Track window = new Track(3);
    /** time, the page of the side panel or -1 when it is closed. */
    final Track panel = new Track(2);
    /** time, where, x, y. */
    final Track mouse = new Track(4);
    /** time, where, x, y, 0 for walking and 1 for anything else. */
    final List<int[]> clicks = new ArrayList<>();
    private final List<List<Object>> pages = new ArrayList<>();
    private final Map<List<Object>, Integer> pageIds = new HashMap<>();
    /** Pose, x, height, y, orientation of each piece of the scene that does not move. */
    final List<int[]> scene = new ArrayList<>();
    private final List<Object[]> worn = new ArrayList<>(), bag = new ArrayList<>(), prayers = new ArrayList<>();
    private final Map<Integer, List<Integer>> byShape = new HashMap<>();
    private int corners;
    /** The clip starts here; what was filmed before it is left out. */
    int from;
    int killedAt = -1, end;

    /** The number of this pose, or -1 when the clip is full. The same shape is stored once. */
    int pose(Mesh mesh, short[] points) {
        if (mesh.corners <= 0 || mesh.corners > MAX_CORNERS || points.length != mesh.corners * 3) return -1;
        int meshId = -1, meshHash = 31 * Arrays.hashCode(mesh.faces) + Arrays.hashCode(mesh.colors);
        List<Integer> alike = byShape.computeIfAbsent(meshHash, key -> new ArrayList<>());
        for (int id : alike) {
            Mesh known = meshes.get(id);
            if (known.corners == mesh.corners && Arrays.equals(known.faces, mesh.faces)
                    && Arrays.equals(known.colors, mesh.colors) && Arrays.equals(known.alpha, mesh.alpha)
                    && Arrays.equals(known.wears, mesh.wears)) meshId = id;
        }
        if (meshId >= 0) {
            for (int id = 0; id < poses.size(); id++)
                if (poseMesh.get(id) == meshId && Arrays.equals(poses.get(id), points)) return id;
        }
        boolean alive = killedAt < 0;
        if (poses.size() >= (alive ? MAX_FIGHT_POSES : MAX_POSES)
            || corners + mesh.corners > (alive ? MAX_FIGHT_CORNERS : MAX_TOTAL_CORNERS)) return -1;
        if (meshId < 0) {
            if (meshes.size() >= (alive ? MAX_MESHES - 50 : MAX_MESHES)) return -1;
            meshId = meshes.size();
            meshes.add(mesh);
            alike.add(meshId);
        }
        corners += mesh.corners;
        poses.add(points);
        poseMesh.add(meshId);
        return poses.size() - 1;
    }

    /** The number of this page. The same one is stored once; when there is no room left, the last one stays. */
    int page(Page page) {
        List<Object> row = page.row();
        Integer known = pageIds.get(row);
        if (known != null) return known;
        if (pages.size() >= MAX_PAGES) return pages.size() - 1;
        pages.add(row);
        pageIds.put(row, pages.size() - 1);
        return pages.size() - 1;
    }

    /** Leaves out what the player saw and did; the fight itself stays. */
    void blind() { camera.used = 0; }

    private Map<String, Object> screen(int start) {
        Map<String, Object> screen = new HashMap<>();
        screen.put("camera", camera.from(start));
        screen.put("window", window.from(start));
        screen.put("panel", panel.from(start));
        screen.put("pages", pages);
        screen.put("mouse", mouse.used == 0 ? new int[0] : mouse.from(start));
        List<int[]> kept = new ArrayList<>();
        for (int[] click : clicks) if (click[0] >= start) kept.add(new int[]{click[0] - start, click[1], click[2], click[3], click[4]});
        screen.put("clicks", kept);
        return screen;
    }

    void worn(int time, List<Integer> items) { change(worn, time, items); }
    void bag(int time, List<Integer> items) { change(bag, time, items); }
    void prayers(int time, List<String> names) { change(prayers, time, names); }

    private static void change(List<Object[]> track, int time, List<?> value) {
        if (track.isEmpty() || !track.get(track.size() - 1)[1].equals(value))
            track.add(new Object[]{time, List.copyOf(value)});
    }

    private static List<Object[]> from(List<Object[]> track, int start) {
        List<Object[]> result = new ArrayList<>();
        for (Object[] row : track) {
            int time = (int) row[0];
            if (time <= start) result.clear();
            result.add(new Object[]{Math.max(0, time - start), row[1]});
        }
        return result;
    }

    byte[] encode(com.google.gson.Gson gson) throws IOException { return encode(gson, true); }

    byte[] encode(com.google.gson.Gson gson, boolean extras) throws IOException { return encode(gson, extras, MAX_CYCLES); }

    /** A film the website takes: of a fight that is too big, as much of the end as fits. */
    byte[] fitting(com.google.gson.Gson gson, boolean extras) throws IOException {
        int longest = Math.min(MAX_CYCLES, end - from);
        byte[] film = encode(gson, extras, longest);
        while (film.length > MAX_BYTES && longest > SHORTEST) {
            longest = Math.max(SHORTEST, longest * 2 / 3);
            film = encode(gson, extras, longest);
        }
        return film;
    }

    /** Without the extras (textures, the prayers above monsters, the player's screen) it is a film that every website version knows. */
    private byte[] encode(com.google.gson.Gson gson, boolean extras, int longest) throws IOException {
        int start = Math.max(from, killedAt < 0 ? end - longest : Math.min(killedAt, end - longest));
        // Actors that were gone before the kept part begins have no place in it.
        int[] actorIds = new int[actors.size()];
        List<Map<String, Object>> cast = new ArrayList<>();
        for (int i = 0; i < actors.size(); i++) {
            Actor actor = actors.get(i);
            actorIds[i] = -1;
            if (actor.to < start || actor.move.used == 0 || actor.pose.used == 0) continue;
            actorIds[i] = cast.size();
            Map<String, Object> row = new HashMap<>();
            row.put("kind", actor.boss ? "boss" : actor.kind);
            row.put("npc", actor.npc);
            row.put("size", actor.size);
            row.put("name", actor.name);
            row.put("from", Math.max(0, actor.from - start));
            row.put("to", actor.to - start);
            row.put("move", actor.move.from(start));
            row.put("pose", actor.pose.from(start));
            row.put("health", actor.health.from(start));
            if (extras && actor.over.used > 0) row.put("over", actor.over.from(start));
            cast.add(row);
        }
        List<int[]> kept = new ArrayList<>();
        for (int[] hit : hits)
            if (hit[0] >= start && actorIds[hit[1]] >= 0) kept.add(new int[]{hit[0] - start, actorIds[hit[1]], hit[2], hit[3]});
        // Shapes that only the part left out needed stay out too. The rest gets new numbers.
        List<short[]> poses = new ArrayList<>();
        List<Integer> poseMesh = new ArrayList<>();
        List<Mesh> meshes = new ArrayList<>();
        int[] poseIds = new int[this.poses.size()], meshIds = new int[this.meshes.size()];
        Arrays.fill(poseIds, -1);
        Arrays.fill(meshIds, -1);
        for (Map<String, Object> row : cast) {
            int[] used = (int[]) row.get("pose");
            for (int i = 1; i < used.length; i += 2) poseIds[used[i]] = 0;
        }
        for (int[] piece : this.scene) poseIds[piece[0]] = 0;
        Map<Integer, short[]> firsts = new HashMap<>();
        for (int id = 0; id < poseIds.length; id++) {
            if (poseIds[id] < 0) continue;
            int old = this.poseMesh.get(id);
            if (meshIds[old] < 0) {
                meshIds[old] = meshes.size();
                meshes.add(this.meshes.get(old));
                firsts.put(meshIds[old], this.poses.get(id));
            }
            poseIds[id] = poses.size();
            poses.add(this.poses.get(id));
            poseMesh.add(meshIds[old]);
        }
        for (Map<String, Object> row : cast) {
            int[] used = (int[]) row.get("pose");
            for (int i = 1; i < used.length; i += 2) used[i] = poseIds[used[i]];
        }
        List<int[]> scene = new ArrayList<>();
        for (int[] piece : this.scene) {
            int[] moved = piece.clone();
            moved[0] = poseIds[piece[0]];
            scene.add(moved);
        }
        List<int[]> shapes = new ArrayList<>();
        for (Mesh mesh : meshes) shapes.add(new int[]{mesh.corners, mesh.faces.length / 3, mesh.alpha == null ? 0 : 1});

        Map<String, Object> header = new HashMap<>();
        header.put("length", end - start);
        header.put("kill", killedAt - start);
        header.put("meshes", shapes);
        header.put("poses", poseMesh);
        header.put("actors", cast);
        header.put("hits", kept);
        header.put("you", you.from(start));
        header.put("worn", from(worn, start));
        header.put("bag", from(bag, start));
        header.put("prayers", from(prayers, start));
        header.put("scene", scene);
        List<int[]> painted = new ArrayList<>();
        for (int id = 0; id < meshes.size(); id++)
            if (meshes.get(id).wears != null)
                painted.add(new int[]{id, (int) Arrays.stream(meshes.get(id).wears).filter(picture -> picture >= 0).count()});
        if (extras) {
            header.put("pictures", pictures.stream().map(picture -> new int[]{picture.size, picture.slideX, picture.slideY})
                .collect(java.util.stream.Collectors.toList()));
            header.put("painted", painted);
            if (camera.used > 0 && window.used > 0 && panel.used > 0) header.put("screen", screen(start));
        }
        byte[] json = gson.toJson(header).getBytes(StandardCharsets.UTF_8);

        var bytes = new ByteArrayOutputStream(1 << 20);
        try (OutputStream out = new GZIPOutputStream(bytes, 1 << 16)) {
            out.write("SKC1".getBytes(StandardCharsets.US_ASCII));
            out.write(new byte[]{(byte) json.length, (byte) (json.length >> 8), (byte) (json.length >> 16), (byte) (json.length >> 24)});
            out.write(json);
            for (Mesh mesh : meshes) {
                out.write(shorts(mesh.faces));
                out.write(shorts(mesh.colors));
            }
            for (int id = 0; id < poses.size(); id++) {
                short[] points = poses.get(id), first = firsts.get(poseMesh.get(id));
                int[] change = new int[points.length];
                // Most corners barely move between poses, so the difference with the first compresses far better.
                for (int i = 0; i < points.length; i++) change[i] = points == first ? points[i] : points[i] - first[i];
                out.write(shorts(change));
            }
            for (Mesh mesh : meshes) if (mesh.alpha != null) out.write(mesh.alpha);
            if (extras) {
                for (Picture picture : pictures) out.write(shorts(widen(picture.pixels)));
                for (int[] row : painted) painted(out, meshes.get(row[0]), row[1]);
            }
        }
        return bytes.toByteArray();
    }

    /** The faces with a picture, which picture, and where their corners are in it. */
    private static void painted(OutputStream out, Mesh mesh, int count) throws IOException {
        int[] faces = new int[count], wears = new int[count], spots = new int[count * 6];
        int used = 0;
        for (int face = 0; face < mesh.wears.length; face++) {
            if (mesh.wears[face] < 0) continue;
            faces[used] = face;
            wears[used] = mesh.wears[face];
            for (int i = 0; i < 6; i++) spots[used * 6 + i] = mesh.spots[face * 6 + i];
            used++;
        }
        out.write(shorts(faces));
        out.write(shorts(wears));
        out.write(shorts(spots));
    }

    private static int[] widen(short[] values) {
        int[] result = new int[values.length];
        for (int i = 0; i < values.length; i++) result[i] = values[i];
        return result;
    }

    private static byte[] shorts(int[] values) {
        byte[] result = new byte[values.length * 2];
        for (int i = 0; i < values.length; i++) {
            result[i * 2] = (byte) values[i];
            result[i * 2 + 1] = (byte) (values[i] >> 8);
        }
        return result;
    }
}
