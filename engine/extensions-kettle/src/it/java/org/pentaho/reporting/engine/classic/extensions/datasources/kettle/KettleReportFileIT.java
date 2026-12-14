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

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.steps.file.BaseFileField;
import org.pentaho.di.trans.steps.fileinput.text.TextFileInputMeta;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.elementfactory.TextFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.io.ByteArrayOutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;

@RunWith( Parameterized.class )
public class KettleReportFileIT {
  private static final String STEP = EmbeddedKettleDataFactoryMetaData.DATA_RETRIEVAL_STEP;
  private static final String REPORT = "report.prpt";
  private static final String TRANSFORMATION = "input.ktr";
  private static final Map<String, String> ORIGINAL_PROPERTIES = new LinkedHashMap<>();

  @ClassRule
  public static TemporaryFolder kettleHome = new TemporaryFolder();

  @Rule
  public TemporaryFolder temporaryFolder = new TemporaryFolder();

  private final String directoryName;
  private final boolean embedded;

  public KettleReportFileIT( final String directoryName, final boolean embedded ) {
    this.directoryName = directoryName;
    this.embedded = embedded;
  }

  @Parameterized.Parameters( name = "{index}: directory={0}, embedded={1}" )
  public static Collection<Object[]> parameters() {
    return Arrays.asList( new Object[][] {
      { "plain", false },
      { "report path", false },
      { "report%20path", false },
      { "report #+% \u00e9", false },
      { "plain", true },
      { "report path", true },
      { "report%20path", true },
      { "report #+% \u00e9", true }
    } );
  }

  @BeforeClass
  public static void bootReporting() {
    for ( String property : new String[] {
      "KETTLE_HOME", "KETTLE_REDIRECT_STDOUT", "KETTLE_REDIRECT_STDERR", "KETTLE_DISABLE_CONSOLE_LOGGING", "DI_HOME"
    } ) {
      ORIGINAL_PROPERTIES.put( property, System.getProperty( property ) );
    }
    System.setProperty( "KETTLE_HOME", kettleHome.getRoot().getAbsolutePath() );
    ClassicEngineBoot.getInstance().start();
  }

  @AfterClass
  public static void restoreProperties() {
    ORIGINAL_PROPERTIES.forEach( ( property, value ) -> {
      if ( value == null ) {
        System.clearProperty( property );
      } else {
        System.setProperty( property, value );
      }
    } );
  }

  @Test( timeout = 60000 )
  public void testUrlLoadedReportReadsTransformationRelativeDataAfterReopening() throws Exception {
    final Path directory = temporaryFolder.newFolder( directoryName ).toPath();
    final Path reportFile = writeReport( directory, "expected" );
    if ( "report%20path".equals( directoryName ) ) {
      writeReport( temporaryFolder.newFolder( "report path" ).toPath(), "wrong-decoded-path" );
    }

    final URL reportUrl = reportFile.toUri().toURL();
    for ( int reopening = 0; reopening < 2; reopening++ ) {
      final ResourceManager manager = new ResourceManager();
      final MasterReport loaded = (MasterReport) manager.createDirectly( reportUrl, MasterReport.class ).getResource();
      for ( int rendering = 0; rendering < 2; rendering++ ) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        CSVReportUtil.createCSV( loaded, output, StandardCharsets.UTF_8.name() );
        assertEquals( Arrays.asList( "expected-first", "expected-second" ),
          output.toString( StandardCharsets.UTF_8 ).lines().collect( Collectors.toList() ) );
      }
    }
  }

  private Path writeReport( final Path directory, final String marker ) throws Exception {
    final Path inputDirectory = embedded ? directory : Files.createDirectory( directory.resolve( "transformations" ) );
    Files.writeString( inputDirectory.resolve( "data.csv" ),
      "value\n" + marker + "-first\n" + marker + "-second\n", StandardCharsets.UTF_8 );

    // Text File Input uses VFS streams, avoiding CsvInput's separate local-path conversion.
    final TextFileInputMeta input = new TextFileInputMeta();
    input.setDefault();
    input.allocate( 1, 1, 0 );
    input.inputFiles.fileName[ 0 ] = "${Internal.Transformation.Filename.Directory}/data.csv";
    input.inputFiles.fileMask[ 0 ] = "";
    input.inputFiles.excludeFileMask[ 0 ] = "";
    input.inputFiles.fileRequired[ 0 ] = "Y";
    input.inputFiles.includeSubFolders[ 0 ] = "N";
    input.content.separator = ",";
    input.content.fileFormat = "Unix";
    input.content.encoding = StandardCharsets.UTF_8.name();
    input.inputFields[ 0 ] = new BaseFileField( "value", -1, -1 );

    final TransMeta transformation = new TransMeta();
    transformation.setName( "relative input" );
    final StepMeta step = new StepMeta( STEP, input );
    step.setDraw( true );
    transformation.addStep( step );
    final byte[] xml = transformation.getXML().getBytes( StandardCharsets.UTF_8 );

    final KettleTransformationProducer producer;
    final boolean specialCharacters = directoryName.startsWith( "report #" );
    final String transformationName = specialCharacters ? "input #+% \u00e9.ktr" : TRANSFORMATION;
    if ( embedded ) {
      producer = new EmbeddedKettleTransformationProducer(
        new FormulaArgument[ 0 ], new FormulaParameter[ 0 ], "relative-input-it", xml );
    } else {
      Files.write( inputDirectory.resolve( transformationName ), xml );
      producer = new KettleTransFromFileProducer( "transformations/" + transformationName, STEP );
    }

    final KettleDataFactory factory = new KettleDataFactory();
    factory.setQuery( "default", producer );
    final MasterReport report = new MasterReport();
    report.setDataFactory( factory );
    report.setQuery( "default" );
    final TextFieldElementFactory field = new TextFieldElementFactory();
    field.setFieldname( "value" );
    field.setMinimumWidth( 100f );
    field.setMinimumHeight( 20f );
    report.getItemBand().addElement( field.createElement() );

    final Path reportFile = directory.resolve( specialCharacters ? "report #+% \u00e9.prpt" : REPORT );
    BundleWriter.writeReportToZipFile( report, reportFile.toFile() );
    return reportFile;
  }
}
