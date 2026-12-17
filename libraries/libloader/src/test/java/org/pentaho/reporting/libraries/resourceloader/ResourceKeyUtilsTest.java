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



package org.pentaho.reporting.libraries.resourceloader;

import junit.framework.TestCase;

import java.io.File;
import java.net.URL;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Test cases for the ResourceKeyUtils class
 *
 * @author David Kincade
 */
public class ResourceKeyUtilsTest extends TestCase {
  public ResourceKeyUtilsTest() {
  }

  public ResourceKeyUtilsTest( final String string ) {
    super( string );
  }

  protected void setUp() throws Exception {
    LibLoaderBoot.getInstance().start();
  }

  public void testFindsLocalFilesThroughBundleParents() throws Exception {
    final File file = new File( "/tmp/report directory/report #+% \u00e9.prpt" ).getAbsoluteFile();
    final ResourceKey parent = new ResourceKey( "test", file.toURI().toURL(), null );
    final ResourceKey bundleEntry = new ResourceKey( parent, "bundle", "content.xml", null );
    assertEquals( file, ResourceKeyUtils.getContextAsFile( bundleEntry ) );
    final File relative = new File( "report.prpt" );
    assertSame( relative, ResourceKeyUtils.getContextAsFile( new ResourceKey( "test", relative, null ) ) );
    assertNull( ResourceKeyUtils.getContextAsFile( null ) );
    assertNull( ResourceKeyUtils.getContextAsFile( new ResourceKey( "test", new URL( "https://example.com/report" ), null ) ) );
  }

  public void testFileUrlContextIgnoresLocalAuthorityAndFragment() throws Exception {
    final File expected = new File( "/tmp/report directory/report.prpt" );
    for ( String value : new String[] {
      "file://localhost/tmp/report%20directory/report.prpt",
      "file:/tmp/report%20directory/report.prpt#section"
    } ) {
      final ResourceKey key = new ResourceKey( "test", new URL( value ), null );
      assertEquals( expected, ResourceKeyUtils.getContextAsFile( key ) );
    }
  }

  public void testFileUrlContextRejectsRemoteAuthority() throws Exception {
    final ResourceKey key = new ResourceKey( "test", new URL( "file://server/tmp/report.prpt" ), null );
    try {
      ResourceKeyUtils.getContextAsFile( key );
      fail( "Expected a non-local file URL authority to be rejected" );
    } catch ( IllegalArgumentException expected ) {
      // Non-local authorities must not be interpreted as local paths.
    }
  }

  public void testGetFactoryParametersAsStringNoParameter() throws ResourceKeyCreationException {
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();
    ResourceKey key = null;
    String stringParameters = null;

    // Test with no factory parameters specified
    key = manager.createKey( "res://org/pentaho/reporting/libraries/resourceloader/test1.properties" );
    assertNotNull( key );
    stringParameters = ResourceKeyUtils.convertFactoryParametersToString( key.getFactoryParameters() );
    assertNull( "Null parameter set should result null", stringParameters );
  }

  public void testGetFactoryParametersAsStringEmptyMap() throws ResourceKeyCreationException {
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();
    ResourceKey key = null;
    String stringParameters = null;
    Map<ParameterKey, Object> factoryParameters = new HashMap<ParameterKey, Object>();

    // Test with empty parameter set
    key =
      manager.createKey( "res://org/pentaho/reporting/libraries/resourceloader/test1.properties", factoryParameters );
    assertNotNull( key );
    stringParameters = ResourceKeyUtils.convertFactoryParametersToString( key.getFactoryParameters() );
    assertNull( "Empty parameter set should result in null", stringParameters );
  }

  public void testGetFactoryParametersAsStringOneParameter() throws ResourceKeyCreationException {
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();
    ResourceKey key = null;
    String stringParameters = null;
    Map<ParameterKey, Object> factoryParameters = new HashMap<ParameterKey, Object>();

    // Test with one parameter
    factoryParameters.put( new FactoryParameterKey( "this" ), "that" );
    key =
      manager.createKey( "res://org/pentaho/reporting/libraries/resourceloader/test1.properties", factoryParameters );
    assertNotNull( key );
    stringParameters = ResourceKeyUtils.convertFactoryParametersToString( key.getFactoryParameters() );
    assertEquals( "Unexpected results with one parameter", "\"f:this=that\"", stringParameters );
  }

  public void testGetFactoryParametersAsStringOneParameterNull() throws ResourceKeyCreationException {
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();
    ResourceKey key = null;
    String stringParameters = null;
    Map<ParameterKey, Object> factoryParameters = new HashMap<ParameterKey, Object>();

    // Test with one parameter that has a null value
    factoryParameters.clear();
    factoryParameters.put( new FactoryParameterKey( "null" ), null );
    key =
      manager.createKey( "res://org/pentaho/reporting/libraries/resourceloader/test1.properties", factoryParameters );
    assertNotNull( key );
    stringParameters = ResourceKeyUtils.convertFactoryParametersToString( key.getFactoryParameters() );
    assertEquals( "Could not handle parameter with a null value", "\"f:null=\"", stringParameters );
  }

  public void testGetFactoryParametersAsStringMultipleParameter() throws ResourceKeyCreationException {
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();
    ResourceKey key = null;
    String stringParameters = null;
    Map<ParameterKey, Object> factoryParameters = new LinkedHashMap<ParameterKey, Object>();

    // Test with multiple parameters (and one has a null value)
    factoryParameters.clear();
    factoryParameters.put( new FactoryParameterKey( manager.getClass().getName() ), new Integer( 10 ) );
    factoryParameters.put( new FactoryParameterKey( "this-one_null" ), null );
    factoryParameters.put( new FactoryParameterKey( "this" ), "that" );
    factoryParameters.put( new FactoryParameterKey( "test with spaces" ), " spaces should be preserved " );
    key =
      manager.createKey( "res://org/pentaho/reporting/libraries/resourceloader/test1.properties", factoryParameters );
    assertNotNull( key );
    stringParameters = ResourceKeyUtils.convertFactoryParametersToString( key.getFactoryParameters() );

    assertEquals( "Map is same", "\"f:org.pentaho.reporting.libraries.resourceloader.ResourceManager=10\"" +
      ":\"f:this-one_null=\"" +
      ":\"f:this=that\"" +
      ":\"f:test with spaces= spaces should be preserved \"", stringParameters );
  }

  /**
   * Tests the parsing of a String into a set of parameters
   */
  public void testGetFactoryParametersFromString() {
    Map map = null;

    // Test null string
    map = ResourceKeyUtils.parseFactoryParametersFromString( null );
    assertNull( "The map should be null if the source string is null", map );

    // Test empty string
    map = ResourceKeyUtils.parseFactoryParametersFromString( "" );
    assertNull( "The map should be null if the source string is blank", map );

    // Test invalid string with no equals signs
    try {
      map = ResourceKeyUtils
        .parseFactoryParametersFromString( "this is a test of the string : a colon : and another:one more" );
      fail( "The parsing should fail if the source string is invalid" );
    } catch ( IllegalStateException ise ) {

    }
    // Test a valid string including a null value in the middle
    map = ResourceKeyUtils.parseFactoryParametersFromString( "\"f:this=that\":" +
      "\"f:null=\":\"f:one=1\":\"f: with spaces = more spaces \":\"f:space= "
      + "\":\"f:junk\":\"f:one=won\":\"f:nullagain=\"" );
    assertNotNull( "The map should not be null if the source string is valid", map );
    assertEquals( "The map should have 6 entries - skipping the junk and not containing a duplicate", 6, map.size() );
    assertEquals( "Invalid value for 'this'", "that", map.get( new FactoryParameterKey( "this" ) ) );
    assertEquals( "Invalid value for ' with spaces '", " more spaces ",
      map.get( new FactoryParameterKey( " with spaces " ) ) );
    assertEquals( "Invalid value for 'space'", " ", map.get( new FactoryParameterKey( "space" ) ) );

    assertTrue( "Could not find entry for 'null'", map.containsKey( new FactoryParameterKey( "null" ) ) );
    assertNull( "Invalid value for 'null'", map.get( new FactoryParameterKey( "null" ) ) );
    assertTrue( "Could not find entry for 'nullagain'", map.containsKey( new FactoryParameterKey( "nullagain" ) ) );
    assertNull( "Invalid value for 'nullagain'", map.get( new FactoryParameterKey( "nullagain" ) ) );

    assertTrue( "Invalid value for 'one'", "1".equals( map.get( new FactoryParameterKey( "one" ) ) )
      || "won".equals( map.get( new FactoryParameterKey( "one" ) ) ) );

    assertTrue( "The map should not contain a value for 'junk'",
      !map.containsKey( new FactoryParameterKey( "junk" ) ) );
  }

  public void testGetSchemaFromString() {
    assertNull( ResourceKeyUtils.readSchemaFromString( null ) );
    assertNull( ResourceKeyUtils.readSchemaFromString( "" ) );
    assertNull( ResourceKeyUtils.readSchemaFromString( "invalid string" ) );
    assertEquals( "sample",
      ResourceKeyUtils.readSchemaFromString( ResourceKeyUtils.SERIALIZATION_PREFIX + "sample;" ) );
    assertEquals( "sample2",
      ResourceKeyUtils.readSchemaFromString( ResourceKeyUtils.SERIALIZATION_PREFIX + "sample2;junk" ) );
    assertEquals( "resourcekey2:sample",
      ResourceKeyUtils.readSchemaFromString( ResourceKeyUtils.SERIALIZATION_PREFIX + "resourcekey2:sample;" ) );
    assertEquals( "resourcekey2:sample2",
      ResourceKeyUtils.readSchemaFromString( ResourceKeyUtils.SERIALIZATION_PREFIX + "resourcekey2:sample2;junk" ) );
  }
}
