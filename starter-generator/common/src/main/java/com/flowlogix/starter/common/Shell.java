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
package com.flowlogix.starter.common;

/// The shell a command to paste is written for, which decides how its arguments are quoted.
public enum Shell {
    /** Bash, Zsh and other POSIX shells. */
    POSIX {
        @Override
        public String quote(String value) {
            // Double quotes also work in cmd.exe, but do not protect characters that POSIX shells expand inside them
            return value.matches("[^\"$`\\\\!]+") ? "\"%s\"".formatted(value)
                    : "'%s'".formatted(value.replace("'", "'\\''"));
        }

        @Override
        public String quoteIfNeeded(String value) {
            return value.matches("[A-Za-z0-9._/-]+") ? value : quote(value);
        }

        @Override
        public String option(String name, String value) {
            return name + "=" + quoteIfNeeded(value);
        }

        @Override
        public String quotedOption(String name, String value) {
            return name + "=" + quote(value);
        }
    },
    /** Windows PowerShell and PowerShell 7. */
    POWERSHELL {
        @Override
        public String quote(String value) {
            // Nothing is expanded inside single quotes, which are escaped by doubling them
            return "'%s'".formatted(value.replace("'", "''"));
        }

        @Override
        public String quoteIfNeeded(String value) {
            return value.matches("[A-Za-z0-9_/][A-Za-z0-9._/-]*") ? value : quote(value);
        }

        // PowerShell splits an unquoted argument that starts with '-' at its first '.', so the whole option is quoted
        @Override
        public String option(String name, String value) {
            String option = name + "=" + value;
            return option.matches("-[A-Za-z0-9_=/-]+") ? option : quote(option);
        }

        @Override
        public String quotedOption(String name, String value) {
            return quote(name + "=" + value);
        }
    };

    /// Quotes a value, so the shell passes it on as it is.
    public abstract String quote(String value);

    /// Quotes a value only if it needs it.
    public abstract String quoteIfNeeded(String value);

    /// An option with its value, such as `--name=value`, quoted only as far as needed.
    public abstract String option(String name, String value);

    /// An option with its value always quoted, as Maven's `-Dname="value"` options are shown.
    public abstract String quotedOption(String name, String value);
}
