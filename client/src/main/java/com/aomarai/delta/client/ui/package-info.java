/**
 * §32.15 UI technical architecture — the {@code ui-toolkit} layer: widgets,
 * layout, theming, docking and input for the Delta editor UI (issue #148,
 * the UI0 toolkit spike of the §32.19 ladder).
 *
 * <p>Layering rules (§32.15): all UI lives in the client module and talks
 * to core only through operation parameters and the command interface
 * (§5.5). This layer is split in two halves:
 *
 * <ul>
 *   <li><b>pure logic</b> ({@code tokens}, {@code layout}, {@code input},
 *       {@code dock}, {@code icons}, {@code profiler}, {@code widgets}):
 *       zero Minecraft imports, headless-unit-testable, deterministic.
 *       The spike seeds UI1/UI2 with these — they are not throwaway;</li>
 *   <li><b>game-facing</b> ({@code ToolkitSpikeScreen}, keybind/dev
 *       wiring): thin MC-API adapters over the pure half, not
 *       unit-tested (the no-bootstrap unit-lane convention), proven
 *       through the nightly preview lane's UI-spike capture instead.</li>
 * </ul>
 *
 * <p>Screen-space UI here is strictly separate from the world-space
 * overlay pipeline ({@code preview/*}, §5): gizmos, ghosts and guides stay
 * there; this layer never touches chunk geometry (§32.15 "keep
 * screen-space UI separate from world-space overlays").
 */
package com.aomarai.delta.client.ui;
