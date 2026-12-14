/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.reporting.engine.classic.extensions.datasources.mondrian;

import junit.framework.TestCase;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.nio.file.Files;
import java.nio.file.Path;

public class SchemaResolverTest extends TestCase {
  public void testRelativeCatalogResolvesAgainstFileUrl() throws Exception {
    final Path directory = Files.createTempDirectory( "report directory " );
    final Path catalog = directory.resolve( "catalog #+% \u00e9.xml" );
    try {
      Files.createFile( catalog );
      final ResourceKey parent = new ResourceKey( "test", directory.resolve( "report file.prpt" ).toUri().toURL(), null );
      final ResourceKey entry = new ResourceKey( parent, "bundle", "content.xml", null );
      assertEquals( catalog.toFile().getAbsolutePath(),
        SchemaResolver.resolveSchema( new ResourceManager(), entry, catalog.getFileName().toString() ) );
    } finally {
      Files.deleteIfExists( catalog );
      Files.deleteIfExists( directory );
    }
  }
}
