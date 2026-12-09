/**
 * Delta's client-only module (§hard rule 2): everything here may reference
 * client packages and is loaded only under {@code Dist.CLIENT}. Shared
 * protocol code lives in the {@code network} module, which this module
 * depends on.
 */
package com.aomarai.delta.client;
