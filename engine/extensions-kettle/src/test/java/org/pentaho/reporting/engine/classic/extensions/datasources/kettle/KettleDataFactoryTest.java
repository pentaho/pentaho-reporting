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



package org.pentaho.reporting.engine.classic.extensions.datasources.kettle;

import org.pentaho.di.core.Const;
import org.pentaho.di.core.vfs.KettleVFS;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.designtime.datafactory.DesignTimeDataFactoryContext;
import org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData;
import org.pentaho.reporting.engine.classic.core.testsupport.DataSourceTestBase;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.io.File;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;

public class KettleDataFactoryTest extends DataSourceTestBase {
  private static final String QUERY =
    "src/test/resources/org/pentaho/reporting/engine/classic/extensions/datasources/kettle/row-gen.ktr";
  private static final String STEP = "Formula";

  private static final String[][] QUERIES_AND_RESULTS = new String[][] {
    { QUERY, "query-1.txt", "design-time-query-1.txt" }
  };

  public KettleDataFactoryTest() {
  }

  public void testSaveAndLoad() throws Exception {
    runSaveAndLoad( QUERIES_AND_RESULTS );
  }

  public void testDerive() throws Exception {
    runDerive( QUERIES_AND_RESULTS );
  }

  public void testSerialize() throws Exception {
    runSerialize( QUERIES_AND_RESULTS );
  }

  public void testQuery() throws Exception {
    runTest( QUERIES_AND_RESULTS );
  }

  public void testDesignTimeSupport() throws Exception {
    runTestDesignTime( QUERIES_AND_RESULTS );
  }

  public void testFileUrlSetsTransformationDirectory() throws Exception {
    final URL fixture = getClass().getResource( "row-gen.ktr" );
    assertNotNull( fixture );
    final Path directory = Files.createTempDirectory( "report path #+% \u00e9 " );
    final Path transformation = directory.resolve(
      File.separatorChar == '/' ? "row gen #?+%20 \u00e9.ktr" : "row gen #+%20 \u00e9.ktr" );
    try {
      Files.copy( new File( fixture.toURI() ).toPath(), transformation );
      final URL url = directory.resolve( "report file.prpt" ).toUri().toURL();
      final ResourceManager manager = new ResourceManager();
      final KettleTransFromFileProducer producer =
        new KettleTransFromFileProducer( transformation.getFileName().toString(), STEP );

      final TransMeta meta = producer.loadTransformation( null, manager, manager.createKey( url ) );

      assertEquals( transformation.toFile().getAbsolutePath(), meta.getFilename() );
      assertEquals( KettleVFS.getInstance( meta.getBowl() ).getFileObject( directory.toString() ).getName().getURI(),
        meta.getVariable( Const.INTERNAL_VARIABLE_TRANSFORMATION_FILENAME_DIRECTORY ) );
    } finally {
      Files.deleteIfExists( transformation );
      Files.deleteIfExists( directory );
    }
  }

  public void testFileUrlPreservesLiteralPercentEscapeInTransformationFilename() throws Exception {
    final URL fixture = getClass().getResource( "row-gen.ktr" );
    assertNotNull( fixture );
    final Path directory = Files.createTempDirectory( "report-percent-" );
    final Path transformation = directory.resolve( "input%20name.ktr" );
    try {
      Files.copy( new File( fixture.toURI() ).toPath(), transformation );
      final ResourceManager manager = new ResourceManager();
      final ResourceKey context = manager.createKey( directory.resolve( "report.prpt" ).toUri().toURL() );
      final KettleTransFromFileProducer producer =
        new KettleTransFromFileProducer( transformation.getFileName().toString(), STEP );
      assertEquals( transformation.toFile().getAbsolutePath(),
        producer.loadTransformation( null, manager, context ).getFilename() );
    } finally {
      Files.deleteIfExists( transformation );
      Files.deleteIfExists( directory );
    }
  }

  public void testEmbeddedTransformationAndQueryHashUseLocalFilePath() throws Exception {
    final File report = new File( "/tmp/report directory/report #+% \u00e9.prpt" ).getAbsoluteFile();
    final ResourceKey urlKey = new ResourceKey( "test", report.toURI().toURL(), null );
    final ResourceKey entry = new ResourceKey( urlKey, "bundle", "content.xml", null );
    final URL fixture = getClass().getResource( "row-gen.ktr" );
    assertNotNull( fixture );
    final EmbeddedKettleTransformationProducer embedded = new EmbeddedKettleTransformationProducer(
      new FormulaArgument[ 0 ], new FormulaParameter[ 0 ], "test",
      Files.readAllBytes( new File( fixture.toURI() ).toPath() ) );
    final TransMeta meta = embedded.loadTransformation( null, new ResourceManager(), entry );
    assertEquals( report.getAbsolutePath(), meta.getFilename() );
    assertEquals( KettleVFS.getInstance( meta.getBowl() )
      .getFileObject( report.toURI().toASCIIString() ).getName().getParent().getURI(),
      meta.getVariable( Const.INTERNAL_VARIABLE_TRANSFORMATION_FILENAME_DIRECTORY ) );

    final KettleTransFromFileProducer producer = new KettleTransFromFileProducer( "row-gen.ktr", STEP );
    assertEquals( producer.getQueryHash( new ResourceManager(), new ResourceKey( "test", report, null ) ),
      producer.getQueryHash( new ResourceManager(), urlKey ) );
  }

  public void testFileUrlAndUnsupportedUrlFilenameResolution() throws Exception {
    final KettleTransFromFileProducer producer = new KettleTransFromFileProducer( "row-gen.ktr", STEP );
    final URL fileUrl = new URL( "file:/tmp/directory%20with%20spaces/row-gen.ktr" );
    final ResourceKey fileKey = new ResourceKey( "test", fileUrl, null );
    final String expectedPath = new File( "/tmp/directory with spaces/row-gen.ktr" ).getAbsolutePath();
    assertEquals( expectedPath, producer.computeFullFilename( fileKey ) );

    final ResourceKey remoteKey = new ResourceKey( fileKey, "test", new URL( "https://example.com/row-gen.ktr" ), null );
    assertEquals( expectedPath, producer.computeFullFilename( remoteKey ) );
    assertNull( producer.computeFullFilename(
      new ResourceKey( "test", new URL( "https://example.com/row-gen.ktr" ), null ) ) );
  }

  public void testInvalidFileUrlFailsExplicitly() throws Exception {
    final KettleTransFromFileProducer producer = new KettleTransFromFileProducer( "row-gen.ktr", STEP );
    final ResourceKey key = new ResourceKey( "test", new URL( "file:/tmp/unescaped space/row-gen.ktr" ), null );
    try {
      producer.computeFullFilename( key );
      fail( "Expected invalid file URL to be rejected" );
    } catch ( IllegalArgumentException e ) {
      assertTrue( e.getCause() instanceof java.net.URISyntaxException );
    }
  }

  protected String getTestDirectory() {
    return "test-src";
  }

  public static void generate() throws Exception {
    final KettleDataFactoryTest test = new KettleDataFactoryTest();
    test.setUp();
    test.runGenerate( QUERIES_AND_RESULTS );
    test.runGenerateDesignTime( QUERIES_AND_RESULTS );
  }

  protected DataFactory createDataFactory( final String query ) throws ReportDataFactoryException {
    final KettleTransFromFileProducer producer = new KettleTransFromFileProducer( query, STEP );

    final KettleDataFactory kettleDataFactory = new KettleDataFactory();
    kettleDataFactory.initialize( new DesignTimeDataFactoryContext() );
    kettleDataFactory.setQuery( "default", producer );
    return kettleDataFactory;
  }

  public void testMetaData() throws ReportDataFactoryException {
    final KettleDataFactory kettleDataFactory = new KettleDataFactory();
    kettleDataFactory.initialize( new DesignTimeDataFactoryContext() );
    kettleDataFactory.setQuery( "default", new KettleTransFromFileProducer( QUERY, STEP ) );

    final DataFactoryMetaData metaData = kettleDataFactory.getMetaData();
    final Object queryHash = metaData.getQueryHash( kettleDataFactory, "default", new StaticDataRow() );
    assertNotNull( queryHash );

    final KettleDataFactory kettleDataFactory2 = new KettleDataFactory();
    kettleDataFactory2.initialize( new DesignTimeDataFactoryContext() );
    kettleDataFactory2.setQuery( "default", new KettleTransFromFileProducer( QUERY + "2", STEP ) );
    kettleDataFactory2.setQuery( "default2", new KettleTransFromFileProducer( QUERY, STEP ) );

    assertNotEquals( "Physical Query is not the same", queryHash,
      metaData.getQueryHash( kettleDataFactory2, "default", new StaticDataRow() ) );
    assertEquals( "Physical Query is the same", queryHash,
      metaData.getQueryHash( kettleDataFactory2, "default2", new StaticDataRow() ) );
  }

  public void testParameter() throws ReportDataFactoryException {
    final KettleDataFactory kettleDataFactory = new KettleDataFactory();
    kettleDataFactory.initialize( new DesignTimeDataFactoryContext() );
    final FormulaParameter[] parameterMappings = {
      FormulaParameter.create( "name", "kettle-name" ),
      FormulaParameter.create( "name2", "k3" ),
      FormulaParameter.create( "name", "k2" )
    };
    final FormulaArgument[] argumentNames = { FormulaArgument.create( "arg0" ) };

    kettleDataFactory
      .setQuery( "default", new KettleTransFromFileProducer( QUERY, STEP, argumentNames, parameterMappings ) );

    final DataFactoryMetaData metaData = kettleDataFactory.getMetaData();
    final String[] fields = metaData.getReferencedFields( kettleDataFactory, "default", new StaticDataRow() );
    assertNotNull( fields );
    assertEquals( 4, fields.length );
    assertEquals( "arg0", fields[ 0 ] );
    assertEquals( "name", fields[ 1 ] );
    assertEquals( "name2", fields[ 2 ] );
    assertEquals( DataFactory.QUERY_LIMIT, fields[ 3 ] );
  }
}
