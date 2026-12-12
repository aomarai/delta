/**
 * Dev-only harnesses for the client module, used by the #110 nightly
 * preview lane (§17.13). Every class here is gated behind an environment
 * variable read once at class init and is a no-op when unset; production
 * code paths never reference this package. Client-only (§hard rule 2).
 */
package com.aomarai.delta.client.dev;
