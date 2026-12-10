/**
 * Delta's server-side module (§hard rule 2): payload registration, the
 * admission pipeline (§20.5) and everything that touches server-only game
 * APIs. Runs on dedicated servers and the integrated server alike; client
 * code never references it. Depends on {@code core}, {@code adapter} and
 * {@code network} (the shared payload table and wire constants).
 */
package com.aomarai.delta.server;
