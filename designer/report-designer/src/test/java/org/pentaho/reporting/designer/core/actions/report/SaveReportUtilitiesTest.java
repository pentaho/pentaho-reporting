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

package org.pentaho.reporting.designer.core.actions.report;

import junit.framework.TestCase;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;

import java.io.File;
import java.net.URL;

public class SaveReportUtilitiesTest extends TestCase {
  public void testCurrentFileResolvesFileUrlThroughBundle() throws Exception {
    final File file = new File( "/tmp/report directory/report #+% \u00e9.prpt" ).getAbsoluteFile();
    final ResourceKey parent = new ResourceKey( "test", file.toURI().toURL(), null );
    final ResourceKey entry = new ResourceKey( parent, "bundle", "content.xml", null );
    assertEquals( file, SaveReportUtilities.getCurrentFile( entry ) );
    assertSame( file, SaveReportUtilities.getCurrentFile( new ResourceKey( "test", file, null ) ) );
    assertNull( SaveReportUtilities.getCurrentFile( null ) );
    assertNull( SaveReportUtilities.getCurrentFile(
      new ResourceKey( "test", new URL( "https://example.com/report" ), null ) ) );
  }
}
