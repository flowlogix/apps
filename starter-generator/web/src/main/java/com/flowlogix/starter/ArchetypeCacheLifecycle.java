/*
 * Copyright (C) 2011-2026 Flow Logix, Inc. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.flowlogix.starter;

import jakarta.annotation.PostConstruct;
import jakarta.ejb.Schedule;
import jakarta.ejb.Singleton;
import jakarta.ejb.Startup;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.inject.Inject;

/**
 * Expires disk ZIPs and follows new releases of the archetype, using deployment-scoped, nonpersistent EJB timers.
 */
@Startup
@Singleton
@TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
public class ArchetypeCacheLifecycle {
    @Inject
    ArchetypeCache cache;
    @Inject
    ArchetypeUpdater updater;

    @PostConstruct
    void warmDefaults() {
        updateArchetype();
    }

    @Schedule(hour = "*", persistent = false)
    public void updateArchetype() {
        updater.update();
        // projects already warmed are reused, so only a new archetype generates them again
        cache.warmDefaults();
    }

    @Schedule(hour = "*", minute = "*", persistent = false)
    public void cleanup() {
        cache.evictExpired();
    }
}
