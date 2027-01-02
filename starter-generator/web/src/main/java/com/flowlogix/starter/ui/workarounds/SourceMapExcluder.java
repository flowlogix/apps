/*
 * Copyright (C) 2011-2027 Flow Logix, Inc. All Rights Reserved.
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
package com.flowlogix.starter.ui.workarounds;

import module java.base;
import module jakarta.servlet;
import module jakarta.faces;

/// Works around Mojarra < 4.1.23 throwing on 23-character missing resource names.
/// Remove once Payara bundles Mojarra 4.1.23 or later, along with its META-INF/services entry.
///
/// An initializer and not a listener: Payara runs Mojarra's ConfigureListener, which reads the parameter,
/// before any other listener
public class SourceMapExcluder implements ServletContainerInitializer {
    @Override
    public void onStartup(Set<Class<?>> classes, ServletContext servletContext) {
        servletContext.setInitParameter(
                ResourceHandler.RESOURCE_EXCLUDES_PARAM_NAME,
                ResourceHandler.RESOURCE_EXCLUDES_DEFAULT_VALUE + " .map");
    }
}
