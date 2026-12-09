/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

/**
 * The Compose BOM for library modules and their tests (docs/decisions/0109). Defaults to the
 * minimum supported BOM (`compose-bom`), and switches to `compose-bom-latest` when
 * `-Pvtfx.composeBom=latest` is passed.
 */
internal fun Project.composeBom(): Provider<MinimalExternalModuleDependency> {
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    val alias =
        when (val selected = providers.gradleProperty("vtfx.composeBom").orNull) {
            null,
            "min" -> "compose-bom"
            "latest" -> "compose-bom-latest"
            else ->
                throw GradleException(
                    "Unknown vtfx.composeBom value '$selected'; expected 'min' or 'latest'."
                )
        }
    return libs.findLibrary(alias).get()
}
