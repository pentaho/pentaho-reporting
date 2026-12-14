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

package org.pentaho.reporting.engine.classic.core.designtime;

import junit.framework.TestCase;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;

import java.io.File;
import java.net.URL;

public class DesignTimeUtilTest extends TestCase {
  public void testReportContextResolvesFileUrlThroughBundle() throws Exception {
    ClassicEngineBoot.getInstance().start();
    final File file = new File( "/tmp/report directory/report #+% \u00e9.prpt" ).getAbsoluteFile();
    final ResourceKey parent = new ResourceKey( "test", file.toURI().toURL(), null );
    final ResourceKey entry = new ResourceKey( parent, "bundle", "content.xml", null );
    final MasterReport report = new MasterReport();
    report.setContentBase( entry );
    assertEquals( file, DesignTimeUtil.getContextAsFile( report ) );
    assertEquals( file, DesignTimeUtil.getContextAsFile( entry ) );
    assertNull( DesignTimeUtil.getContextAsFile(
      new ResourceKey( "test", new URL( "https://example.com/report" ), null ) ) );
  }
}
