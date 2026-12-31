package com.soulrend;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.DecorativeObject;
import net.runelite.api.GameObject;
import net.runelite.api.GraphicsObject;
import net.runelite.api.GroundObject;
import net.runelite.api.Hitsplat;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Prayer;
import net.runelite.api.Projectile;
import net.runelite.api.Renderable;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Skill;
import net.runelite.api.Texture;
import net.runelite.api.Tile;
import net.runelite.api.WallObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/**
 * Films one boss fight for a replay on the website: the player's own character, the boss, whatever attacks
 * the player, their projectiles, hits and effects on the ground, and the floor around them. Never another player.
 *
 * <p>Belongs to no event type: give it the NPCs that count and it films from first contact. The clip runs from
 * the attack behind the first hit until the monster is gone, its death included. Game thread only, until {@link #take()} hands over the clip. The idea comes from HC Kill Cam; this is our own code.
 */
final class KillcamRecorder {
    private static final int AFTER_KILL = 300; // Six seconds at most, for a body that stays.
    private static final int LOST_CONTACT = 3000; // A minute away from the boss: the next contact is a new fight.
    private static final int SWING = 150; // An attack starts at most this long before its hit lands.
    private static final int MOVE_EVERY = 5, RANGE = 14, MAX_ACTORS = 200, MAX_EXTRAS = 8, MAX_SCENE_CORNERS = 90_000;
    private static final int HIDDEN = 12345678; // The game's mark for a floor corner that is not drawn.
    private static final int HEAD_ICONS = 440; // The game's sprites of the prayers above a head.

    /** The nine thralls of the Arceuus spellbook. */
    private static final Set<Integer> THRALLS = Set.of(NpcID.ARCEUUS_THRALL_GHOST_LESSER, NpcID.ARCEUUS_THRALL_GHOST_SUPERIOR,
        NpcID.ARCEUUS_THRALL_GHOST_GREATER, NpcID.ARCEUUS_THRALL_SKELETON_LESSER, NpcID.ARCEUUS_THRALL_SKELETON_SUPERIOR,
        NpcID.ARCEUUS_THRALL_SKELETON_GREATER, NpcID.ARCEUUS_THRALL_ZOMBIE_LESSER, NpcID.ARCEUUS_THRALL_ZOMBIE_SUPERIOR,
        NpcID.ARCEUUS_THRALL_ZOMBIE_GREATER);

    private final Predicate<NPC> targets;
    /** Whether the place is filmed only once the film is wanted, see {@link #surroundings(Client)}. */
    private final boolean placeLater;
    private boolean placed;
    private KillcamClip clip;
    private int started, contactAt, originX, originY;
    private final Map<Object, KillcamClip.Actor> cast = new IdentityHashMap<>();
    private final Map<String, Integer> poses = new HashMap<>();
    /** The place in the clip of each game texture, -1 for one that can't be filmed. */
    private final Map<Integer, Integer> pictures = new HashMap<>();
    private int sceneCorners;
    private boolean broken, gone;
    private NPC killed;
    /** When each monster's fight began, and the attacks that no hit followed yet. */
    private final Map<Actor, Integer> fights = new IdentityHashMap<>();
    private final Map<Actor, List<Integer>> attacks = new IdentityHashMap<>();
    private final KillcamScreen screen;
    private boolean blind;
    private int myAnimation = -1;
    private final Map<Actor, Integer> theirAnimation = new IdentityHashMap<>();

    KillcamRecorder(int[] npcIds) {
        this(npc -> Arrays.stream(npcIds).anyMatch(id -> id == npc.getId()), false, () -> true);
    }

    KillcamRecorder(Predicate<NPC> targets, boolean placeLater, BooleanSupplier mouse) {
        screen = new KillcamScreen(mouse);
        this.targets = targets;
        this.placeLater = placeLater;
    }

    /** Every client tick. Trouble here may never reach the attempt itself: the replay just stops. */
    void clientTick(Client client) {
        if (broken || done(client.getGameCycle())) return;
        try { film(client); }
        catch (RuntimeException ex) { broken = true; clip = null; }
    }

    private boolean done(int cycle) {
        return clip != null && clip.killedAt >= 0 && (gone || cycle - started > clip.killedAt + AFTER_KILL);
    }

    private void film(Client client) {
        Player me = client.getLocalPlayer();
        WorldView view = client.getTopLevelWorldView();
        if (me == null || view == null || me.getLocalLocation() == null || me.getWorldView() != view) return;
        int cycle = client.getGameCycle();
        NPC target = null, thrall = thrall(client, view);
        List<NPC> attackers = new ArrayList<>();
        boolean there = false;
        for (NPC npc : view.npcs()) {
            there |= npc != null && npc == killed;
            if (npc == null || npc.getLocalLocation() == null) continue;
            boolean fighting = npc.getInteracting() == me || me.getInteracting() == npc || npc == thrall;
            if (fighting && (target == null || me.getInteracting() == npc) && targets.test(npc)) target = npc;
            if (fighting || cast.containsKey(npc)) attackers.add(npc);
        }
        if (target != null) {
            if (clip == null || clip.killedAt < 0 && cycle - contactAt > LOST_CONTACT) begin(client, view, target, cycle);
            contactAt = cycle;
        }
        if (clip == null) return;
        if (killed != null && !there) { // The death is over; the last thing filmed is the end.
            gone = true;
            return;
        }
        int time = cycle - started;
        clip.end = time;
        screen(() -> screen.look(client, view, clip, time, originX, originY));
        attack(me, attackers, time);
        follow(client, view, me, "player", 0, 1, null, time);
        int room = MAX_EXTRAS - (int) attackers.stream().filter(cast::containsKey).count();
        for (NPC npc : attackers) {
            if (npc != target && !cast.containsKey(npc) && --room < 0) continue;
            var shape = npc.getTransformedComposition();
            follow(client, view, npc, "npc", npc.getId(), shape == null ? 1 : shape.getSize(), npc.getName(), time);
        }
        for (Projectile shot : client.getProjectiles()) if (ours(shot, me)) fly(client, view, shot, cycle, time);
        var effects = view.getGraphicsObjects();
        if (effects != null) for (GraphicsObject effect : effects) effect(client, view, effect, me, cycle, time);
    }

    /** The player's own thrall. The game doesn't say whose one is, so with someone else's beside it neither is filmed. */
    private NPC thrall(Client client, WorldView view) {
        if (clip == null || client.getVarbitValue(VarbitID.ARCEUUS_RESURRECTION_ACTIVE) != 1) return null;
        NPC mine = null;
        for (NPC npc : view.npcs()) {
            if (npc == null || !THRALLS.contains(npc.getId()) || !(npc.getInteracting() instanceof NPC)
                || !cast.containsKey(npc.getInteracting())) continue;
            if (mine != null) return null;
            mine = npc;
        }
        return mine;
    }

    /** What the player saw is an extra: trouble there leaves the fight itself alone. */
    private void screen(Runnable work) {
        if (blind) return;
        try { work.run(); }
        catch (RuntimeException ex) {
            blind = true;
            clip.blind();
        }
    }

    /** The player chose something in the game: a prayer, food, the monster. */
    void clicked(Client client, MenuAction action) {
        if (clip == null || broken || done(client.getGameCycle())) return;
        int time = Math.min(clip.end, client.getGameCycle() - started);
        screen(() -> screen.clicked(client, clip, action, time));
    }

    private void begin(Client client, WorldView view, NPC target, int cycle) {
        clip = new KillcamClip();
        blind = false;
        screen.begin();
        cast.clear();
        poses.clear();
        pictures.clear();
        fights.clear();
        attacks.clear();
        theirAnimation.clear();
        myAnimation = -1;
        started = cycle;
        sceneCorners = 0;
        LocalPoint at = target.getLocalLocation();
        originX = view.getBaseX() * 128 + at.getX();
        originY = view.getBaseY() * 128 + at.getY();
        placed = false;
        if (!placeLater) surroundings(client);
        stats(client, 0);
    }

    /** Notes the start of each attack between the player and a monster. */
    private void attack(Player me, List<NPC> around, int time) {
        int mine = me.getAnimation();
        for (NPC npc : around) {
            if (fights.containsKey(npc)) continue;
            int theirs = npc.getAnimation();
            Integer before = theirAnimation.put(npc, theirs);
            boolean attacked = mine >= 0 && mine != myAnimation && me.getInteracting() == npc
                || theirs >= 0 && (before == null || theirs != before) && npc.getInteracting() == me;
            if (attacked) attacks.computeIfAbsent(npc, key -> new ArrayList<>()).add(time);
        }
        myAnimation = mine;
    }

    /** The first hit between the player and a monster: the fight began with the attack behind it. */
    private void struck(Actor npc, int time) {
        if (fights.containsKey(npc)) return;
        fights.put(npc, attacks.getOrDefault(npc, List.of()).stream().filter(at -> at >= time - SWING)
            .min(Integer::compare).orElse(time));
        attacks.remove(npc);
    }

    private void follow(Client client, WorldView view, Actor actor, String kind, int npc, int size, String name, int time) {
        KillcamClip.Actor role = cast.get(actor);
        if (role == null) {
            role = new KillcamClip.Actor(kind, npc, size, name == null ? "" : net.runelite.client.util.Text.removeTags(name), time);
            if (!enter(actor, role)) return;
        }
        role.to = time;
        LocalPoint at = actor.getLocalLocation();
        if (time % MOVE_EVERY == 0 || role.move.lastTime() < role.from) {
            move(role, time, x(view, at.getX()), height(view, at), y(view, at.getY()), actor.getCurrentOrientation());
        }
        if (actor.getHealthRatio() >= 0 && actor.getHealthScale() > 0)
            role.health.add(time, actor.getHealthRatio(), actor.getHealthScale());

        // A shape is read once per animation frame; after that only its number is kept.
        int animation = actor.getAnimation();
        var outfit = actor instanceof Player ? ((Player) actor).getPlayerComposition() : null;
        String key = kind + npc + ":" + (outfit == null ? 0 : Arrays.hashCode(outfit.getEquipmentIds()))
            + ":" + animation + ":" + (animation >= 0 ? actor.getAnimationFrame() + ":" + actor.getPoseAnimation()
                : actor.getPoseAnimation() + ":" + actor.getPoseAnimationFrame())
            + effects(actor);
        pose(client, role, key, actor, time);
        if (actor instanceof NPC) {
            int over = prayer((NPC) actor);
            if (over >= 0 || role.over.lastTime() >= 0) role.over.add(time, over);
        }
    }

    /** What moves around the body itself, such as a barrage or a vengeance: it is part of the shape. */
    private static String effects(Actor actor) {
        var effects = actor.getSpotAnims();
        if (effects == null) return "";
        var key = new StringBuilder();
        for (var effect : effects) key.append(':').append(effect.getId()).append('/').append(effect.getFrame());
        return key.toString();
    }

    /** Which prayer a monster has above its head, or -1. */
    private static int prayer(NPC npc) {
        int[] from = npc.getOverheadArchiveIds();
        short[] icons = npc.getOverheadSpriteIds();
        if (from == null || icons == null) return -1;
        for (int i = 0; i < Math.min(from.length, icons.length); i++) if (from[i] == HEAD_ICONS && icons[i] >= 0) return icons[i];
        return -1;
    }

    private void pose(Client client, KillcamClip.Actor role, String key, Renderable thing, int time) {
        Integer pose = poses.get(key);
        if (pose == null) {
            pose = shape(client, thing.getModel());
            poses.put(key, pose);
        }
        if (pose >= 0) role.pose.add(time, pose);
    }

    /** Gives something new a place in the film. A long fight is full of projectiles: then the oldest one goes. */
    private boolean enter(Object thing, KillcamClip.Actor role) {
        if (clip.actors.size() < MAX_ACTORS) clip.actors.add(role);
        else {
            int oldest = -1;
            for (int i = 0; i < clip.actors.size(); i++) {
                KillcamClip.Actor old = clip.actors.get(i);
                if (old.kind.equals("shot") && old.to < role.from - 1 && (oldest < 0 || old.to < clip.actors.get(oldest).to)) oldest = i;
            }
            if (oldest < 0) return false;
            KillcamClip.Actor gone = clip.actors.set(oldest, role); // No hit names a projectile, so its number is free.
            cast.values().remove(gone);
        }
        cast.put(thing, role);
        return true;
    }

    private static void move(KillcamClip.Actor role, int time, int x, int height, int y, int orientation) {
        int before = role.move.lastTime();
        int[] row = {time, x, height, y, orientation & 2047};
        if (role.move.same(row)) return;
        if (time - (long) before > MOVE_EVERY) role.move.hold(time - MOVE_EVERY);
        role.move.add(row);
    }

    /** Projectiles between the player and an NPC. One that involves another player would show where they stand. */
    private boolean ours(Projectile shot, Player me) {
        Actor from = shot.getSourceActor(), to = shot.getTargetActor();
        if (from instanceof Player && from != me || to instanceof Player && to != me) return false;
        // What a monster in this fight throws at a place has no target.
        return from == me || to == me || to == null && from instanceof NPC && cast.containsKey(from);
    }

    private void fly(Client client, WorldView view, Projectile shot, int cycle, int time) {
        if (cycle < shot.getStartCycle() || shot.getRemainingCycles() <= 0) return;
        KillcamClip.Actor role = cast.get(shot);
        if (role == null) {
            role = new KillcamClip.Actor("shot", 0, 1, "", time);
            if (!enter(shot, role)) return;
        }
        pose(client, role, "shot" + shot.getId() + ":" + shot.getAnimationFrame(), shot, time);
        role.to = time;
        role.move.add(time, x(view, (int) shot.getX()), (int) shot.getZ(), y(view, (int) shot.getY()), shot.getOrientation() & 2047);
    }

    /** Something the game draws on the ground for a moment, such as falling rocks or a pool. It belongs to nobody. */
    private void effect(Client client, WorldView view, GraphicsObject effect, Player me, int cycle, int time) {
        LocalPoint at = effect.getLocation();
        if (at == null || effect.finished() || cycle < effect.getStartCycle() || effect.getLevel() != view.getPlane()
            || at.distanceTo(me.getLocalLocation()) > RANGE * 128) return;
        KillcamClip.Actor role = cast.get(effect);
        if (role == null) {
            role = new KillcamClip.Actor("shot", 0, 1, "", time);
            if (!enter(effect, role)) return;
        }
        pose(client, role, "effect" + effect.getId() + ":" + effect.getAnimationFrame(), effect, time);
        role.to = time;
        role.move.add(time, x(view, at.getX()), effect.getZ(), y(view, at.getY()), 0);
    }

    void hit(Actor actor, Hitsplat splat, int cycle) {
        KillcamClip.Actor role = clip == null || done(cycle) ? null : cast.get(actor);
        if (role == null) return;
        if (actor instanceof Player) {
            for (Object other : cast.keySet())
                if (other instanceof NPC && ((NPC) other).getInteracting() == actor) struck((NPC) other, cycle - started);
        } else if (splat.isMine()) struck(actor, cycle - started);
        if (clip.hits.size() >= KillcamClip.MAX_HITS) clip.hits.remove(0); // The end of a long fight matters most.
        clip.hits.add(new int[]{Math.min(clip.end, cycle - started), clip.actors.indexOf(role), splat.getAmount(), splat.getHitsplatType()});
    }

    /** Whether this death is the kill that ends the film. */
    boolean died(NPC npc, int cycle) { return targets.test(npc) && counted(npc, cycle); }

    /** The game counted the kill, for a boss whose death alone doesn't say so. @param npc the boss as last fought */
    boolean counted(NPC npc, int cycle) {
        KillcamClip.Actor role = clip == null ? null : cast.get(npc);
        if (role == null || clip.killedAt >= 0) return false;
        role.boss = true;
        clip.killedAt = Math.min(clip.end, cycle - started);
        clip.from = Math.min(clip.killedAt, fights.getOrDefault(npc, role.from));
        killed = npc;
        return true;
    }

    void gameTick(Client client) {
        if (clip == null || broken || done(client.getGameCycle())) return;
        // Never later than the last picture: the website refuses a film with something after its end.
        try { stats(client, Math.min(clip.end, client.getGameCycle() - started)); }
        catch (RuntimeException ex) { broken = true; clip = null; }
    }

    private void stats(Client client, int time) {
        var icon = client.getLocalPlayer().getOverheadIcon();
        clip.you.add(time, client.getBoostedSkillLevel(Skill.HITPOINTS), client.getRealSkillLevel(Skill.HITPOINTS),
            client.getBoostedSkillLevel(Skill.PRAYER), client.getRealSkillLevel(Skill.PRAYER),
            client.getVarpValue(VarPlayerID.SA_ENERGY) / 10, icon == null ? -1 : icon.ordinal());
        clip.worn(time, items(client.getItemContainer(InventoryID.WORN), 14));
        clip.bag(time, items(client.getItemContainer(InventoryID.INV), 28));
        List<String> on = new ArrayList<>();
        for (Prayer prayer : Prayer.values()) if (client.isPrayerActive(prayer)) on.add(prayer.name());
        clip.prayers(time, on);
    }

    /** Item and quantity for each slot, 0 and 0 when it is empty. */
    private static List<Integer> items(ItemContainer container, int slots) {
        List<Integer> result = new ArrayList<>();
        var items = container == null ? null : container.getItems();
        for (int slot = 0; slot < slots; slot++) {
            boolean filled = items != null && slot < items.length && items[slot] != null && items[slot].getId() > 0;
            result.add(filled ? items[slot].getId() : 0);
            result.add(filled ? items[slot].getQuantity() : 0);
        }
        return result;
    }

    /** Something went wrong and this recorder films nothing more. */
    boolean failed() { return broken; }

    /** The kill and the death are filmed. */
    boolean finished(int cycle) { return clip != null && done(cycle); }

    /** What was filmed, or null without a kill. The recorder is done after this. */
    KillcamClip take() {
        KillcamClip result = clip != null && clip.killedAt >= 0 ? clip : null;
        broken = true;
        clip = null;
        cast.clear();
        poses.clear();
        return result;
    }

    // Shapes ---------------------------------------------------------------------------------------------

    private int x(WorldView view, int local) { return view.getBaseX() * 128 + local - originX; }
    private int y(WorldView view, int local) { return view.getBaseY() * 128 + local - originY; }

    private static int height(WorldView view, LocalPoint at) {
        int[][] floor = view.getTileHeights()[view.getPlane()];
        int tileX = at.getSceneX(), tileY = at.getSceneY(), dx = at.getX() & 127, dy = at.getY() & 127;
        if (tileX < 0 || tileY < 0 || tileX + 1 >= floor.length || tileY + 1 >= floor[tileX].length) return 0;
        int south = floor[tileX][tileY] * (128 - dx) + floor[tileX + 1][tileY] * dx;
        int north = floor[tileX][tileY + 1] * (128 - dx) + floor[tileX + 1][tileY + 1] * dx;
        return (south * (128 - dy) + north * dy) >> 14;
    }

    private int shape(Client client, Model model) {
        if (model == null || model.getVerticesCount() <= 0) return -1;
        int count = model.getFaceCount();
        int[] a = model.getFaceIndices1(), b = model.getFaceIndices2(), c = model.getFaceIndices3();
        int[] colorA = model.getFaceColors1(), colorB = model.getFaceColors2(), colorC = model.getFaceColors3();
        byte[] clear = model.getFaceTransparencies();
        short[] textures = model.getFaceTextures();
        int[] faces = new int[count * 3], colors = new int[count * 3];
        byte[] alpha = new byte[count];
        int[] wears = new int[count];
        short[] spots = new short[count * 6];
        boolean seeThrough = false, painted = false;
        int used = 0;
        for (int face = 0; face < count; face++) {
            if (colorC[face] == -2) continue; // Not drawn by the game either.
            boolean flat = colorC[face] == -1;
            int texture = textures == null ? -1 : textures[face];
            faces[used * 3] = a[face];
            faces[used * 3 + 1] = b[face];
            faces[used * 3 + 2] = c[face];
            colors[used * 3] = color(client, texture, colorA[face]);
            colors[used * 3 + 1] = color(client, texture, flat ? colorA[face] : colorB[face]);
            colors[used * 3 + 2] = color(client, texture, flat ? colorA[face] : colorC[face]);
            alpha[used] = (byte) (clear == null ? 255 : 255 - (clear[face] & 255));
            seeThrough |= alpha[used] != -1;
            wears[used] = texture < 0 ? -1 : picture(client, texture);
            if (wears[used] >= 0) {
                painted = true;
                spots(model, face, spots, used * 6);
            }
            used++;
        }
        if (used == 0) return -1;
        int corners = model.getVerticesCount();
        float[] x = model.getVerticesX(), up = model.getVerticesY(), z = model.getVerticesZ();
        short[] points = new short[corners * 3];
        for (int i = 0; i < corners; i++) {
            points[i] = near(x[i]);
            points[corners + i] = near(up[i]);
            points[corners * 2 + i] = near(z[i]);
        }
        return clip.pose(new KillcamClip.Mesh(corners, Arrays.copyOf(faces, used * 3), Arrays.copyOf(colors, used * 3),
            seeThrough ? Arrays.copyOf(alpha, used) : null, painted ? Arrays.copyOf(wears, used) : null,
            painted ? Arrays.copyOf(spots, used * 6) : null), points);
    }

    /** Where a face's corners are in its picture: the game lays the picture over a triangle that the model names. */
    private static void spots(Model model, int face, short[] result, int at) {
        int[] corners = {model.getFaceIndices1()[face], model.getFaceIndices2()[face], model.getFaceIndices3()[face]};
        byte[] names = model.getTextureFaces();
        int name = names == null || names[face] == -1 ? -1 : names[face] & 255;
        int a = name < 0 ? corners[0] : model.getTexIndices1()[name], b = name < 0 ? corners[1] : model.getTexIndices2()[name],
            c = name < 0 ? corners[2] : model.getTexIndices3()[name];
        float[] start = corner(model, a), right = minus(corner(model, b), start), down = minus(corner(model, c), start);
        float[] out = cross(right, down), alongX = cross(down, out), alongY = cross(right, out);
        float[] uv = new float[6];
        for (int i = 0; i < 3; i++) {
            float[] spot = minus(corner(model, corners[i]), start);
            uv[i * 2] = dot(alongX, spot) / dot(alongX, right);
            uv[i * 2 + 1] = dot(alongY, spot) / dot(alongY, down);
        }
        spots(uv, result, at);
    }

    /** The picture repeats, so whole pictures are left off to keep the numbers small. */
    private static void spots(float[] uv, short[] result, int at) {
        for (int axis = 0; axis < 2; axis++) {
            double whole = Math.floor(Math.min(uv[axis], Math.min(uv[axis + 2], uv[axis + 4])));
            for (int i = axis; i < 6; i += 2) result[at + i] = near((float) ((uv[i] - whole) * 1024));
        }
    }

    private static float[] corner(Model model, int i) {
        return new float[]{model.getVerticesX()[i], model.getVerticesY()[i], model.getVerticesZ()[i]};
    }

    private static float[] minus(float[] a, float[] b) { return new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    private static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    private static float[] cross(float[] a, float[] b) {
        return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    /** The place in the clip of a game texture, or -1 when it can't be filmed: then only its colour is. */
    private int picture(Client client, int texture) {
        Integer known = pictures.get(texture);
        if (known != null) return known;
        var provider = client.getTextureProvider();
        int[] pixels = provider == null || clip.pictures.size() >= KillcamClip.MAX_PICTURES ? null : provider.load(texture);
        int size = pixels == null ? 0 : (int) Math.sqrt(pixels.length), result = -1;
        if (size == 64 || size == 128) {
            short[] small = new short[size * size];
            for (int i = 0; i < small.length; i++) {
                int rgb = pixels[i];
                small[i] = (short) (rgb == 0 ? 0 : 0x8000 | (rgb >> 19 & 31) << 10 | (rgb >> 11 & 31) << 5 | rgb >> 3 & 31);
            }
            Texture[] all = provider.getTextures();
            Texture moving = all == null || texture >= all.length ? null : all[texture];
            int speed = moving == null ? 0 : Math.max(0, Math.min(64, moving.getAnimationSpeed()));
            int way = moving == null ? 0 : moving.getAnimationDirection();
            clip.pictures.add(new KillcamClip.Picture(size, way == 2 ? -speed : way == 4 ? speed : 0,
                way == 1 ? -speed : way == 3 ? speed : 0, small));
            result = clip.pictures.size() - 1;
        }
        if (pixels != null) pictures.put(texture, result); // One that is still loading gets another chance.
        return result;
    }

    private static short near(float value) {
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(value)));
    }

    /** A textured face only holds its brightness; the texture's own colour stands in for the picture. */
    private static int color(Client client, int texture, int hsl) {
        if (texture < 0 || client.getTextureProvider() == null) return hsl & 0xFFFF;
        return client.getTextureProvider().getDefaultColor(texture) & 0xFF80 | Math.max(0, Math.min(127, hsl));
    }

    /** Game thread: the floor and scenery where the fight began, once, if the player is still around. */
    void surroundings(Client client) {
        WorldView view = client.getTopLevelWorldView();
        if (clip == null || placed || view == null) return;
        var at = new LocalPoint(originX - view.getBaseX() * 128, originY - view.getBaseY() * 128, view.getId());
        placed = true;
        try { surroundings(client, view, at); }
        catch (RuntimeException ex) { clip.scene.clear(); } // A fight on an empty stage is still a fight.
    }

    private void surroundings(Client client, WorldView view, LocalPoint at) {
        int plane = view.getPlane();
        Tile[][] tiles = view.getScene().getTiles()[plane];
        int[][] heights = view.getTileHeights()[plane];
        var floor = new Floor();
        List<Tile> near = new ArrayList<>();
        for (int x = Math.max(0, at.getSceneX() - RANGE); x <= Math.min(tiles.length - 1, at.getSceneX() + RANGE); x++)
            for (int y = Math.max(0, at.getSceneY() - RANGE); y <= Math.min(tiles[x].length - 1, at.getSceneY() + RANGE); y++)
                if (tiles[x][y] != null) {
                    near.add(tiles[x][y]);
                    ground(client, view, floor, tiles[x][y], x, y, heights);
                }
        int pose = floor.points.isEmpty() ? -1 : clip.pose(floor.mesh(), floor.points());
        if (pose >= 0) clip.scene.add(new int[]{pose, 0, 0, 0, 0});
        // The closest things first: when there is no room for everything, the edge goes.
        near.sort(java.util.Comparator.comparingInt(tile -> tile.getLocalLocation().distanceTo(at)));
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        for (Tile tile : near) {
            GroundObject flat = tile.getGroundObject();
            if (flat != null) place(client, view, flat.getRenderable(), flat.getX(), flat.getZ(), flat.getY(), 0);
            WallObject wall = tile.getWallObject();
            if (wall != null) {
                place(client, view, wall.getRenderable1(), wall.getX(), wall.getZ(), wall.getY(), 0);
                place(client, view, wall.getRenderable2(), wall.getX(), wall.getZ(), wall.getY(), 0);
            }
            DecorativeObject decor = tile.getDecorativeObject();
            if (decor != null) {
                place(client, view, decor.getRenderable(), decor.getX() + decor.getXOffset(), decor.getZ(), decor.getY() + decor.getYOffset(), 0);
                place(client, view, decor.getRenderable2(), decor.getX(), decor.getZ(), decor.getY(), 0);
            }
            GameObject[] objects = tile.getGameObjects();
            if (objects != null) for (GameObject object : objects)
                if (object != null && !(object.getRenderable() instanceof Actor) && seen.put(object, true) == null)
                    place(client, view, object.getRenderable(), object.getX(), object.getZ(), object.getY(), object.getModelOrientation());
        }
    }

    private void place(Client client, WorldView view, Renderable thing, int x, int height, int y, int orientation) {
        if (thing == null || clip.scene.size() >= 1500 || clip.poses.size() >= KillcamClip.MAX_FIGHT_POSES) return;
        Model model = thing instanceof Model ? (Model) thing : thing.getModel();
        if (model == null || sceneCorners + model.getVerticesCount() > MAX_SCENE_CORNERS) return;
        int before = clip.poses.size(), pose = shape(client, model);
        if (pose < 0) return;
        if (clip.poses.size() > before) sceneCorners += model.getVerticesCount();
        clip.scene.add(new int[]{pose, x(view, x), height, y(view, y), orientation & 2047});
    }

    private void ground(Client client, WorldView view, Floor floor, Tile tile, int tileX, int tileY, int[][] heights) {
        SceneTilePaint paint = tile.getSceneTilePaint();
        SceneTileModel model = tile.getSceneTileModel();
        if (paint != null && paint.getNeColor() != HIDDEN && tileX + 1 < heights.length && tileY + 1 < heights[tileX].length) {
            int west = x(view, tileX * 128), east = west + 128, south = y(view, tileY * 128), north = south + 128;
            int texture = paint.getTexture();
            int sw = floor.corner(west, heights[tileX][tileY], south), se = floor.corner(east, heights[tileX + 1][tileY], south);
            int nw = floor.corner(west, heights[tileX][tileY + 1], north), ne = floor.corner(east, heights[tileX + 1][tileY + 1], north);
            int swColor = color(client, texture, paint.getSwColor()), seColor = color(client, texture, paint.getSeColor());
            int nwColor = color(client, texture, paint.getNwColor()), neColor = color(client, texture, paint.getNeColor());
            int picture = texture < 0 ? -1 : picture(client, texture);
            floor.face(ne, nw, se, neColor, nwColor, seColor, picture, west, south);
            floor.face(sw, se, nw, swColor, seColor, nwColor, picture, west, south);
        } else if (model != null) {
            int[] vertexX = model.getVertexX(), vertexUp = model.getVertexY(), vertexY = model.getVertexZ();
            int[] a = model.getFaceX(), b = model.getFaceY(), c = model.getFaceZ();
            int[] colorA = model.getTriangleColorA(), colorB = model.getTriangleColorB(), colorC = model.getTriangleColorC();
            int[] textures = model.getTriangleTextureId();
            int[] corner = new int[vertexX.length];
            for (int i = 0; i < corner.length; i++) corner[i] = floor.corner(x(view, vertexX[i]), vertexUp[i], y(view, vertexY[i]));
            for (int i = 0; i < a.length; i++) {
                if (colorA[i] == HIDDEN) continue;
                int texture = textures == null ? -1 : textures[i];
                floor.face(corner[a[i]], corner[b[i]], corner[c[i]], color(client, texture, colorA[i]),
                    color(client, texture, colorB[i]), color(client, texture, colorC[i]),
                    texture < 0 ? -1 : picture(client, texture), x(view, tileX * 128), y(view, tileY * 128));
            }
        }
    }

    /** All floor tiles as one shape. */
    private static final class Floor {
        final List<int[]> points = new ArrayList<>(), faces = new ArrayList<>(), colors = new ArrayList<>();
        final List<Integer> wears = new ArrayList<>();
        final List<short[]> spots = new ArrayList<>();

        int corner(int x, int up, int y) {
            points.add(new int[]{x, up, y});
            return points.size() - 1;
        }

        /** On the floor a picture is one tile big, from the tile's south-west corner. */
        void face(int a, int b, int c, int colorA, int colorB, int colorC, int picture, int west, int south) {
            float[] uv = new float[6];
            int[] corners = {a, b, c};
            for (int i = 0; i < 3; i++) {
                uv[i * 2] = (points.get(corners[i])[0] - west) / 128f;
                uv[i * 2 + 1] = (points.get(corners[i])[2] - south) / 128f;
            }
            short[] spot = new short[6];
            KillcamRecorder.spots(uv, spot, 0);
            wears.add(picture);
            spots.add(spot);
            faces.add(new int[]{a, b, c});
            colors.add(new int[]{colorA, colorB, colorC});
        }

        KillcamClip.Mesh mesh() {
            boolean painted = wears.stream().anyMatch(picture -> picture >= 0);
            short[] where = new short[spots.size() * 6];
            for (int i = 0; i < where.length; i++) where[i] = spots.get(i / 6)[i % 6];
            return new KillcamClip.Mesh(points.size(), flat(faces), flat(colors), null,
                painted ? wears.stream().mapToInt(Integer::intValue).toArray() : null, painted ? where : null);
        }

        short[] points() {
            short[] result = new short[points.size() * 3];
            for (int i = 0; i < points.size(); i++)
                for (int axis = 0; axis < 3; axis++) result[points.size() * axis + i] = near(points.get(i)[axis]);
            return result;
        }

        private static int[] flat(List<int[]> rows) { return rows.stream().flatMapToInt(Arrays::stream).toArray(); }
    }
}
