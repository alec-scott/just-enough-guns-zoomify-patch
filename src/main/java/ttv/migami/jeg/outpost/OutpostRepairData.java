package ttv.migami.jeg.outpost;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import ttv.migami.jeg.Reference;

final class OutpostRepairData extends SavedData {
    private record Group(BlockState state, long[] positions) {
        static final Codec<Group> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockState.CODEC.fieldOf("state").forGetter(Group::state),
                Codec.LONG_STREAM.fieldOf("positions").forGetter(g -> java.util.Arrays.stream(g.positions))
        ).apply(i, (state, positions) -> new Group(state, positions.toArray())));
    }

    static final class Job {
        static final Codec<Job> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(j -> j.origin),
                Codec.BOOL.fieldOf("lost").forGetter(j -> j.lost),
                Codec.LONG.fieldOf("resume").forGetter(j -> j.resume),
                Group.CODEC.listOf().fieldOf("damage").forGetter(Job::groups),
                Codec.intRange(0, 36).optionalFieldOf("waveRemaining", 0).forGetter(j -> j.waveRemaining),
                Codec.LONG.optionalFieldOf("waveNext", 0L).forGetter(j -> j.waveNext),
                Codec.LONG.optionalFieldOf("waveEnd", 0L).forGetter(j -> j.waveEnd)
        ).apply(i, Job::new));

        final BlockPos origin;
        final LinkedHashMap<BlockPos, BlockState> damage = new LinkedHashMap<>();
        boolean lost;
        long resume;
        int waveRemaining;
        long waveNext;
        long waveEnd;

        Job(BlockPos origin) {
            this(origin, false, 0, List.of(), 0, 0, 0);
        }

        private Job(BlockPos origin, boolean lost, long resume, List<Group> groups,
                    int waveRemaining, long waveNext, long waveEnd) {
            this.waveRemaining = waveRemaining;
            this.waveNext = waveNext;
            this.waveEnd = waveEnd;
            this.origin = origin;
            this.lost = lost;
            this.resume = resume;
            for (Group group : groups) {
                for (long pos : group.positions) damage.put(BlockPos.of(pos), group.state);
            }
        }

        private List<Group> groups() {
            Map<BlockState, List<BlockPos>> byState = new HashMap<>();
            damage.forEach((pos, state) -> byState.computeIfAbsent(state, key -> new ArrayList<>()).add(pos));
            return byState.entrySet().stream().map(e -> new Group(e.getKey(),
                    e.getValue().stream().mapToLong(BlockPos::asLong).toArray())).toList();
        }
    }

    static final Codec<OutpostRepairData> CODEC = Job.CODEC.listOf().xmap(OutpostRepairData::new,
            data -> List.copyOf(data.jobs.values()));
    static final SavedDataType<OutpostRepairData> TYPE = new SavedDataType<>(
            Reference.id("outpost_repairs"), () -> new OutpostRepairData(List.of()), CODEC, null);

    final Map<BlockPos, Job> jobs = new HashMap<>();

    private OutpostRepairData(List<Job> jobs) {
        for (Job job : jobs) this.jobs.put(job.origin, job);
    }
}
