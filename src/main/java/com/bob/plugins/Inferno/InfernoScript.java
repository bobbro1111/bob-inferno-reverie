package com.bob.plugins.Inferno;

import com.bob.plugins.Inferno.behaviors.BankingBehavior;
import com.bob.plugins.Inferno.behaviors.EnterBehavior;
import com.bob.plugins.Inferno.behaviors.InfernoBehavior;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.Client;
import dev.reverie.api.methods.walking.impl.Walking;
import dev.reverie.api.randoms.BreakSolver;
import dev.reverie.api.randoms.RandomEvent;
import dev.reverie.api.randoms.RandomSolver;
import dev.reverie.api.script.AbstractScript;
import dev.reverie.api.script.Category;
import dev.reverie.api.script.ScriptManifest;
import dev.reverie.api.script.listener.AnimationListener;
import dev.reverie.api.script.listener.ChatListener;
import dev.reverie.api.script.listener.GameTickListener;
import dev.reverie.api.wrappers.widgets.Menu;
import dev.reverie.api.wrappers.widgets.message.Message;
import net.runelite.api.NPC;
import net.runelite.api.Player;

import java.awt.Graphics2D;
import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reverie entry point. The order of behaviours (Inferno > Finished > Banking > Enter > Idle) is the
 * if-chain in {@link #onLoop()}.
 *
 * Threads: listeners only record what happened (a tick arrived, an animation changed, a chat line);
 * everything that reads the game and clicks runs in onLoop on the script thread, once per game tick.
 */
@ScriptManifest(
        category = Category.MINIGAME,
        name = "Bob Inferno",
        author = "Bob",
        version = 0.23,
        description = "Completes all 69 waves of the Inferno",
        image = "",
        useReverieSkin = false
)
public class InfernoScript extends AbstractScript implements GameTickListener, AnimationListener, ChatListener {
    private static final Log log = Log.get(InfernoScript.class);
    /** How long onLoop waits for the next tick before returning to let the client check random events. */
    private static final long TICK_WAIT_MILLIS = 50;

    private final InfernoConfig config = new InfernoConfig();
    private final LinkedBlockingQueue<Integer> ticks = new LinkedBlockingQueue<>();
    private BankingBehavior banking;
    private EnterBehavior enter;
    private InfernoBehavior inferno;
    private InfernoOverlay overlay;

    private long startMillis;
    private long nextOutsideStep;
    private long lastTickMillis;
    private static final long RELOGIN_GAP_MILLIS = 4_000;
    private boolean cancelled;
    private boolean hadMenuManipulation;
    private boolean hadNoClickWalk;
    private Boolean hadMouseMove;
    private boolean settingsTaken;

    @Override
    public void onStart() {
        start(new String[0]);
    }

    /** Parameters: "nogui" starts with the saved settings; "key=value" overrides one setting. */
    @Override
    public void onStart(String... params) {
        start(params == null ? new String[0] : params);
    }

    private void start(String[] params) {
        log.info("Starting Bob Inferno, build {}", InfernoHelper.BUILD);
        try {
            config.load();
        } catch (IOException e) {
            log.warn("Could not read {}: {}", InfernoConfig.file(), e.getMessage());
        }
        boolean gui = true;
        for (String param : params) {
            String p = param.trim();
            int eq = p.indexOf('=');
            if (p.equalsIgnoreCase("nogui")) {
                gui = false;
            } else if (eq > 0) {
                config.set(p.substring(0, eq).trim(), p.substring(eq + 1));
            }
        }
        if (gui && !InfernoConfigDialog.show(config)) {
            cancelled = true;
            return;
        }
        try {
            config.save();
        } catch (IOException e) {
            log.warn("Could not save {}: {}", InfernoConfig.file(), e.getMessage());
        }

        banking = new BankingBehavior(config);
        enter = new EnterBehavior(config, banking);
        inferno = new InfernoBehavior(config);
        overlay = new InfernoOverlay(inferno, this::formattedRuntime);
        startMillis = System.currentTimeMillis();
        inferno.reset();
        banking.reset();
        TaskTracker.set("Idle");

        hadMenuManipulation = Menu.isMenuManipulationActive();
        hadNoClickWalk = Walking.isNoClickWalkEnabled();
        hadMouseMove = Rv.mouseMoveWhenManipulating();
        settingsTaken = true;
        enforceInputSettings(true);
    }

    /**
     * Menu manipulation and no-click walking keep the cursor out of whatever is not sent through
     * {@code platform.Direct}, so they are switched on at start-up and checked again every tick:
     * something else turning them off mid-run would quietly spread a tick's actions over several.
     */
    private void enforceInputSettings(boolean first) {
        if (!Menu.isMenuManipulationActive()) {
            Menu.toggleMenuManipulation(true);
            if (!first) {
                log.warn("Menu manipulation had been switched off; switched it back on");
            }
            if (!Menu.isMenuManipulationActive()) {
                log.error("Menu manipulation could not be switched on: actions will be too slow for the Inferno");
            }
        }
        if (Boolean.TRUE.equals(Rv.mouseMoveWhenManipulating())) {
            Rv.setMouseMoveWhenManipulating(false); // moving the cursor to each target costs the time manipulation saves
        }
        if (!Walking.isNoClickWalkEnabled()) {
            Walking.toggleNoClickWalk(true);
        }
        if (first) {
            log.info("Input: menu manipulation={} move mouse when manipulating={} no-click walk={}",
                    Menu.isMenuManipulationActive(), Rv.mouseMoveWhenManipulating(), Walking.isNoClickWalkEnabled());
        }
    }

    private String formattedRuntime() {
        long seconds = (System.currentTimeMillis() - startMillis) / 1000;
        return String.format("%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    }

    @Override
    public int onLoop() {
        if (cancelled) {
            return -1;
        }
        Integer tick;
        try {
            tick = ticks.poll(TICK_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
        if (tick == null) {
            return 1;
        }
        // Behind by more than one tick (a random solver ran, or a slow step outside): only the newest counts.
        int skipped = 0;
        Integer newer;
        while ((newer = ticks.poll()) != null) {
            tick = newer;
            skipped++;
        }
        if (skipped > 0 && inferno.inside()) {
            log.warn("Fell {} tick(s) behind inside the Inferno (now at tick {})", skipped, tick);
        }
        // No tick for several seconds while inside: a logout and re-login, whoever handled it.
        long nowMillis = System.currentTimeMillis();
        if (inferno.inside() && lastTickMillis > 0 && nowMillis - lastTickMillis > RELOGIN_GAP_MILLIS) {
            log.warn("No game tick for {} ms inside the Inferno; treating it as a re-login", nowMillis - lastTickMillis);
            inferno.onRelogin();
        }
        lastTickMillis = nowMillis;

        enforceInputSettings(false);
        inferno.onTick(tick);
        if (inferno.fatal() != null) {
            TaskTracker.set(inferno.fatal());
            log.info("Stopping: {}", TaskTracker.get());
            return -1;
        }
        if (InfernoHelper.inInferno()) {
            return 1;
        }
        return outside();
    }

    /** Outside the Inferno, at most one step per {@code nextOutsideStep} interval: finished, bank, enter, idle. */
    private int outside() {
        long now = System.currentTimeMillis();
        if (now < nextOutsideStep) {
            return 1;
        }
        int wait;
        if (finished()) {
            TaskTracker.set(inferno.outcome() == InfernoBehavior.Outcome.COMPLETED ? "Inferno completed" : "Died");
            log.info("Stopping: {}", TaskTracker.get());
            return -1;
        } else if (banking.applies()) {
            wait = banking.bank();
            if (wait == BankingBehavior.STOP) {
                log.info("Stopping: {}", TaskTracker.get());
                return -1;
            }
        } else if (enter.applies()) {
            wait = enter.enter();
        } else {
            TaskTracker.set(config.prayerOnly() ? "Prayer only: waiting for the Inferno" : "Idle");
            wait = 600;
        }
        nextOutsideStep = now + wait;
        return 1;
    }

    /** The run that just ended calls for stopping. Otherwise the outcome is cleared and the loop goes on. */
    private boolean finished() {
        InfernoBehavior.Outcome outcome = inferno.outcome();
        if (outcome == InfernoBehavior.Outcome.NONE) {
            return false;
        }
        boolean stop = config.prayerOnly()
                ? false
                : outcome == InfernoBehavior.Outcome.COMPLETED ? config.stopOnCape() : config.stopOnDeath();
        if (!stop) {
            inferno.clearOutcome();
        }
        return stop;
    }

    /** No breaks inside the Inferno: a break mid-wave is a death. Other solvers (login, welcome screen) still run. */
    @Override
    public boolean onSolverStart(RandomSolver solver) {
        boolean isBreak = solver instanceof BreakSolver || solver.getEvent() == RandomEvent.BREAK;
        if (isBreak && inferno != null && (inferno.inside() || InfernoHelper.inInferno())) {
            log.info("Break refused: inside the Inferno (wave {})", inferno.wave());
            return false;
        }
        return true;
    }

    /** A solver finished. After the login solver that means we were logged out mid-run. */
    @Override
    public void onSolverEnd(RandomSolver solver) {
        if (inferno != null && solver != null && solver.getEvent() == RandomEvent.LOGIN) {
            log.warn("Logged back in after a logout (wave {}); requesting real input so attacks resume", inferno.wave());
            inferno.onRelogin();
        }
    }

    @Override
    public void onExit() {
        log.info("Stopping");
        if (inferno != null) {
            inferno.reset();
        }
        if (settingsTaken) {
            Menu.toggleMenuManipulation(hadMenuManipulation);
            Walking.toggleNoClickWalk(hadNoClickWalk);
            if (hadMouseMove != null) {
                Rv.setMouseMoveWhenManipulating(hadMouseMove);
            }
        }
    }

    @Override
    public void onPaint(Graphics2D g) {
        InfernoOverlay o = overlay;
        if (o != null) {
            o.paint(g);
        }
    }

    // ---- listeners: record only, never touch the game from here ----

    @Override
    public void onGameTick() {
        InfernoBehavior i = inferno;
        if (i == null) {
            return;
        }
        int tick = Client.getGameTick();
        i.tracker().onTickSeen(tick);
        ticks.offer(tick);
    }

    // Both forms are overridden because it is not documented which one the client calls; the trackers
    // ignore the same animation reported twice.
    @Override
    public void onNpcAnimation(NPC npc) {
        InfernoBehavior i = inferno;
        if (i != null && npc != null) {
            i.onNpcAnimation(npc.getId(), npc.getIndex(), npc.getAnimation());
        }
    }

    @Override
    public void onNpcAnimation(NPC npc, int previous, int current) {
        InfernoBehavior i = inferno;
        if (i != null && npc != null) {
            i.onNpcAnimation(npc.getId(), npc.getIndex(), current);
        }
    }

    @Override
    public void onPlayerAnimation(Player player) {
        InfernoBehavior i = inferno;
        if (i != null && player != null) {
            i.onPlayerAnimation(player.getAnimation());
        }
    }

    @Override
    public void onPlayerAnimation(Player player, int previous, int current) {
        InfernoBehavior i = inferno;
        if (i != null && player != null) {
            i.onPlayerAnimation(current);
        }
    }

    @Override
    public void onMessage(Message message) {
        InfernoBehavior i = inferno;
        String s = message == null ? null : message.getMessage();
        if (i == null || s == null || !s.toLowerCase().contains("wave:")) {
            return;
        }
        String[] parts = s.split("(?i)wave:\\s*");
        if (parts.length > 1) {
            String number = parts[1].replaceAll("<[^>]*>", "").trim().split("\\D", 2)[0];
            try {
                int wave = Integer.parseInt(number);
                log.info("Wave number: {}", wave);
                i.onWaveMessage(wave);
            } catch (NumberFormatException ignored) {
                // not a wave announcement
            }
        }
    }
}
