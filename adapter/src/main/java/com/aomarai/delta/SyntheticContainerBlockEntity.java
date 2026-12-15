package com.aomarai.delta;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * Custom-data block entity for the synthetic registry (#124, §33.15): an
 * {@code int charge} and a {@code String label} persisted through the
 * 1.21.11 {@link ValueOutput}/{@link ValueInput} hooks. The round-trip
 * proof (§12 M6) requires {@code saveWithFullMetadata} to reproduce
 * arbitrary modded entity data byte-for-byte — vanilla schemas (chest
 * items, sign text) alone would not prove that.
 */
public class SyntheticContainerBlockEntity extends BlockEntity {

    /** Default payload written on placement (§33.11 default data on place). */
    public static final int DEFAULT_CHARGE = 0;
    public static final String DEFAULT_LABEL = "";

    private static final String CHARGE_KEY = "charge";
    private static final String LABEL_KEY = "label";

    private int charge;
    private String label;

    public SyntheticContainerBlockEntity(BlockPos pos, BlockState state) {
        super(SyntheticRegistry.SYNTHETIC_BE_TYPE.get(), pos, state);
        this.charge = DEFAULT_CHARGE;
        this.label = DEFAULT_LABEL;
    }

    public int getCharge() {
        return charge;
    }

    public void setCharge(int charge) {
        this.charge = charge;
        setChanged();
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
        setChanged();
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        output.putInt(CHARGE_KEY, charge);
        output.putString(LABEL_KEY, label);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        this.charge = input.getIntOr(CHARGE_KEY, DEFAULT_CHARGE);
        this.label = input.getStringOr(LABEL_KEY, DEFAULT_LABEL);
    }
}
