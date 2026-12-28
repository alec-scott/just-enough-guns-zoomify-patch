package ttv.migami.jeg.client.medal;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

final class Medal {
    private final Identifier texture;
    private final Component text;
    private final SoundEvent sound;
    private final boolean streak;
    private int ticks;

    Medal(Identifier texture, Component text, SoundEvent sound, boolean streak, int ticks) {
        this.texture = texture;
        this.text = text;
        this.sound = sound;
        this.streak = streak;
        this.ticks = ticks;
    }

    Identifier texture() {
        return texture;
    }

    Component text() {
        return text;
    }

    SoundEvent sound() {
        return sound;
    }

    boolean streak() {
        return streak;
    }

    boolean tick() {
        ticks--;
        return ticks <= 0;
    }
}
