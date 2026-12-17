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



package org.pentaho.reporting.libraries.resourceloader.loader;

import junit.framework.TestCase;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;
import org.pentaho.reporting.libraries.resourceloader.FactoryParameterKey;
import org.pentaho.reporting.libraries.resourceloader.LibLoaderBoot;
import org.pentaho.reporting.libraries.resourceloader.ParameterKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceKeyCreationException;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.reporting.libraries.resourceloader.ResourceKeyUtils;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

public class URLResourceLoaderTest {
  private static final String STRING_SERIALIZATION_PREFIX = "resourcekey:"; //$NON-NLS-1$
  private static final String DESERIALIZE_PREFIX = STRING_SERIALIZATION_PREFIX + URLResourceLoader.class.getName();
  private static final String URL1 = "http://www.pentaho.com/index.html";
  private static final String URL2 = "http://www.pentaho.com/images/pentaho_logo.png";


  @Before
  public void setUp() throws Exception {
    LibLoaderBoot.getInstance().start();
  }

  /**
   * Tests the serialization of File based resource keys
   */
  @Test
  public void testSerialize() throws Exception {
    final URLResourceLoader resourceLoader = new URLResourceLoader();
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();
    ResourceKey key = null;
    Map<ParameterKey, Object> factoryParameters = new LinkedHashMap<ParameterKey, Object>();
    String serializedVersion = null;

    // Test with null parameter
    try {
      serializedVersion = resourceLoader.serialize( null, key );
      fail( "Serialization with a null paramter should throw a NullPointerException" ); //$NON-NLS-1$
    } catch ( NullPointerException npe ) {
      // success
    }

    // Test with a file instead of a URL
    try {
      final File tempFile = File.createTempFile( "unittest", "test" );
      tempFile.deleteOnExit();
      key = manager.createKey( tempFile );
      serializedVersion = resourceLoader.serialize( key, key );
      fail( "The resource key should not handled by the URL resource loader" ); //$NON-NLS-1$
    } catch ( IllegalArgumentException iae ) {
      // success
    }

    // Create a key from the temp file
    key = manager.createKey( new URL( URL1 ) );
    serializedVersion = resourceLoader.serialize( key, key );
    assertNotNull( "The returned key should not be null", key ); //$NON-NLS-1$
    assertTrue( "Serialized verison does not start with the correct header", serializedVersion //$NON-NLS-1$
      .startsWith( STRING_SERIALIZATION_PREFIX ) );
    assertTrue( "Serialized version does not contain the correct schema information", serializedVersion //$NON-NLS-1$
      .startsWith( STRING_SERIALIZATION_PREFIX + resourceLoader.getClass().getName() + ';' ) );
    assertTrue( "Serialized version should contain the filename", serializedVersion.endsWith( URL1 ) ); //$NON-NLS-1$

    // Create a key as a relative path from the above key
    key = manager.deriveKey( key, "images/pentaho_logo.png" );
    assertNotNull( key );
    serializedVersion = resourceLoader.serialize( key, key );
    assertNotNull( serializedVersion );
    assertTrue( "Serialized verison does not start with the correct header", serializedVersion //$NON-NLS-1$
      .startsWith( STRING_SERIALIZATION_PREFIX ) );
    assertTrue( "Serialized version does not contain the correct schema information", serializedVersion //$NON-NLS-1$
      .startsWith( STRING_SERIALIZATION_PREFIX + resourceLoader.getClass().getName() + ';' ) );
    assertTrue( "Serialized version should contain the filename", serializedVersion.endsWith( URL2 ) ); //$NON-NLS-1$

    // Create a key with factory parameters
    factoryParameters.put( new FactoryParameterKey( "this" ), "that" );
    factoryParameters.put( new FactoryParameterKey( "null" ), null );
    key = manager.createKey( new URL( URL1 ), factoryParameters );
    serializedVersion = resourceLoader.serialize( key, key );

    assertEquals( "resourcekey:org.pentaho.reporting.libraries.resourceloader.loader.URLResourceLoader;" +
      "http://www.pentaho.com/index.html;\"\"\"f:this=that\"\":\"\"f:null=\"\"\"", serializedVersion );
  }

  /**
   * Tests the deserialization of File based resource keys
   */
  @Test
  public void testDeserializer() throws Exception {
    final URLResourceLoader resourceLoader = new URLResourceLoader();

    // Test deserializing invalid strings
    try {
      resourceLoader.deserialize( null, null );
      fail( "deserialize of a null string should throw an exception" );
    } catch ( IllegalArgumentException iae ) {
      // success
    }

    try {
      resourceLoader.deserialize( null, "" );
      fail( "deserialize of an empty string should throw an exception" );
    } catch ( ResourceKeyCreationException rkce ) {
      // success
    }

    try {
      resourceLoader.deserialize( null, STRING_SERIALIZATION_PREFIX + this.getClass().getName() + ';' + URL1 );
      fail( "deserialize with an invalid resource class name should throw an exception" );
    } catch ( ResourceKeyCreationException rkce ) {
      // success
    }

    try {
      resourceLoader.deserialize( null, DESERIALIZE_PREFIX + ":/tmp" );
      fail( "deserialize with an invalid file should thrown an exception" );
    } catch ( ResourceKeyCreationException rkce ) {
      // success
    }

    final ResourceKey key1 = resourceLoader.deserialize( null, DESERIALIZE_PREFIX + ';' + URL1 +
      ";\"\"\"f:this=that\"\":\"\"f:invalid\"\":\"\"f:null=\"\"\"" );
    assertNotNull( key1 );
    assertTrue( key1.getIdentifier() instanceof URL );
    assertEquals( URLResourceLoader.class.getName(), key1.getSchema() );
    assertEquals( new URL( URL1 ), key1.getIdentifier() );
    assertEquals( 2, key1.getFactoryParameters().size() );
    assertTrue( !key1.getFactoryParameters().containsKey( new FactoryParameterKey( "invalid" ) ) );
    assertTrue( key1.getFactoryParameters().containsKey( new FactoryParameterKey( "null" ) ) );
    assertNull( key1.getFactoryParameters().get( new FactoryParameterKey( "null" ) ) );
    assertEquals( "that", key1.getFactoryParameters().get( new FactoryParameterKey( "this" ) ) );
  }

  /**
   * This is a happy path "round-trip" test which should demonstrate the serializing and deserializing a resource key
   * should produce the same key
   */
  @Test
  public void testSerializeDeserializeRoundtrip() throws Exception {
    final URLResourceLoader resourceLoader = new URLResourceLoader();
    final Map<ParameterKey, Object> factoryParams = new HashMap<ParameterKey, Object>();
    final ResourceManager manager = new ResourceManager();
    manager.registerDefaults();

    factoryParams.put( new FactoryParameterKey( "this" ), "that" );
    factoryParams.put( new FactoryParameterKey( "null" ), null );
    final ResourceKey originalKey = manager.createKey( URL1, factoryParams );

    final String serializedVersion = resourceLoader.serialize( null, originalKey );
    final ResourceKey duplicateKey = resourceLoader.deserialize( null, serializedVersion );
    assertNotNull( duplicateKey );
    assertTrue( originalKey.equals( duplicateKey ) );
  }

  @Test
  public void testEncodesAllUrlInputFormsWithoutDoubleEncoding() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final String input = "file:/tmp/report directory/input%20name+%file-\u00e9.ktr";
    final String expected = "file:/tmp/report%20directory/input%20name+%25file-%C3%A9.ktr";
    final ResourceKey fromString = loader.createKey( input, null );
    final ResourceKey fromUrl = loader.createKey( new URL( input ), null );
    assertEquals( expected, fromString.getIdentifier().toString() );
    assertEquals( expected, fromUrl.getIdentifier().toString() );
    assertEquals( expected, loader.createKey( expected, null ).getIdentifier().toString() );
    final String serialized = ResourceKeyUtils.createStringResourceKey( URLResourceLoader.SCHEMA_NAME, input, null );
    assertEquals( expected, loader.deserialize( null, serialized ).getIdentifier().toString() );
  }

  @Test
  public void testCreateKeyPreservesTrailingSpacesInStringUrls() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    assertEquals( "https://example.com/report?q=value%20",
      loader.createKey( "https://example.com/report?q=value ", null ).getIdentifier().toString() );
    assertEquals( "file:/tmp/report%20",
      loader.createKey( "file:/tmp/report ", null ).getIdentifier().toString() );
    assertEquals( "/tmp/report ", loader.toURL( loader.createKey( "file:/tmp/report ", null ) )
      .toURI().getPath() );
  }

  @Test
  public void testPreservesUnicodeIdentityAcrossUrlInputForms() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    for ( String name : new String[] { "caf\u00e9", "cafe\u0301", "report-\uD83D\uDE80" } ) {
      final String path = "/tmp/" + name + "/input " + name + ".ktr";
      final String input = "file:" + path;
      for ( Object value : new Object[] { input, new URL( input ) } ) {
        final ResourceKey key = loader.createKey( value, null );
        final URL url = loader.toURL( key );
        assertEquals( path, url.toURI().getPath() );
        assertTrue( url.toExternalForm().chars().allMatch( c -> c < 128 ) );
        assertEquals( key, loader.deserialize( null, loader.serialize( null, key ) ) );
      }
    }
  }

  @Test
  public void testPreservesUnicodeIdentityInDerivedUrls() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final ResourceKey fileParent = loader.createKey( "file:/tmp/cafe\u0301/report.prpt", null );
    final ResourceKey remoteParent = loader.createKey( "https://example.com/reports/report.xml", null );
    for ( String name : new String[] { "caf\u00e9", "cafe\u0301", "report-\uD83D\uDE80" } ) {
      final String filename = name + " #+%.ktr";
      final URL local = loader.toURL( loader.deriveKey(
        fileParent, filename.replace( "#", "%23" ).replace( "?", "%3F" ), null ) );
      assertEquals( "/tmp/cafe\u0301/" + filename, local.toURI().getPath() );

      final URL remote = loader.toURL(
        loader.deriveKey( remoteParent, "../" + name + ".xml?q=" + name + "#" + name, null ) );
      assertEquals( "/" + name + ".xml", remote.toURI().getPath() );
      assertEquals( "q=" + name, remote.toURI().getQuery() );
      assertEquals( name, remote.toURI().getFragment() );
      assertTrue( remote.toExternalForm().chars().allMatch( c -> c < 128 ) );
    }
  }

  @Test
  public void testDerivesLocalRelativeFilenameWithColon() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final ResourceKey parent = loader.createKey( "file:/tmp/report.prpt", null );
    final String filename = "2026-12-15T20:28.ktr";
    final ResourceKey derived = loader.deriveKey( parent, filename, null );
    assertEquals( new File( "/tmp/" + filename ), ResourceKeyUtils.getContextAsFile( derived ) );
  }

  @Test
  public void testPreservesScopedIpv6HostEscapesWhenCreatingAndDerivingKeys() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final String scopedUrl = "http://[fe80::1%2512]/report.xml";
    final ResourceKey parent = loader.createKey( new URL( scopedUrl ), null );
    assertEquals( scopedUrl, loader.toURL( parent ).toExternalForm() );

    final ResourceKey child = loader.deriveKey( parent, "next.xml", null );
    assertEquals( "http://[fe80::1%2512]/next.xml", loader.toURL( child ).toExternalForm() );
  }

  @Test
  public void testPreservesEscapedUserInfoAcrossResourceKeyRoundTrips() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final String originalUrl = "ftp://user:p%40ss@example.com/report.xml";
    final ResourceKey key = loader.createKey( new URL( originalUrl ), null );
    assertEquals( originalUrl, loader.toURL( key ).toExternalForm() );

    final ResourceKey roundTripped = loader.deserialize( null, loader.serialize( null, key ) );
    assertEquals( originalUrl, loader.toURL( roundTripped ).toExternalForm() );
  }

  @Test
  public void testPreservesEscapedHostAcrossResourceKeyRoundTrips() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    for ( String originalUrl : new String[] {
      "http://exa%6dple.com/report.xml",
      "ftp://user:p%2540ss@exa%6dple.com/report%2520.xml",
      "ftp://user:p%2540ss@[fe80::1%2512]/report%2520.xml"
    } ) {
      final ResourceKey key = loader.createKey( originalUrl, null );
      assertEquals( originalUrl, loader.toURL( key ).toExternalForm() );
      assertEquals( originalUrl,
        loader.toURL( loader.deserialize( null, loader.serialize( null, key ) ) ).toExternalForm() );
    }
  }

  @Test
  public void testDerivesFileUrlReferencesWithQueryAndFragment() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final File file = File.createTempFile( "url-reference-", ".xml" );
    try {
      final ResourceKey parent = loader.createKey( file.toURI().toURL(), null );
      final URL fragment = loader.toURL( loader.deriveKey( parent, "#section", null ) );
      assertEquals( file.toURI().getPath(), fragment.toURI().getPath() );
      assertEquals( "section", fragment.getRef() );
      try ( java.io.InputStream input = fragment.openStream() ) {
        assertEquals( -1, input.read() );
      }

      final URL child = loader.toURL( loader.deriveKey( parent, "other.xml?mode=1#part", null ) );
      assertTrue( child.getPath().endsWith( "/other.xml" ) );
      assertEquals( "mode=1", child.getQuery() );
      assertEquals( "part", child.getRef() );
    } finally {
      java.nio.file.Files.deleteIfExists( file.toPath() );
    }
  }

  @Test
  public void testRejectsMalformedUnicodeExplicitly() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    for ( String input : new String[] { "file:/tmp/\uD800.ktr", "file:/tmp/\uDC00.ktr" } ) {
      try {
        loader.createKey( input, null );
        fail( "Expected malformed Unicode to be rejected" );
      } catch ( ResourceKeyCreationException e ) {
        assertTrue( e.getCause() instanceof URISyntaxException );
      }
    }
  }

  @Test
  public void testDerivesLocalFilenamesWithReservedCharacters() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final ResourceKey parent = loader.createKey( "file:/tmp/report directory/report.prpt", null );
    final ResourceKey child = loader.deriveKey( parent, "input name+%23%3F%file-\u00e9.ktr", null );
    assertEquals( new File( "/tmp/report directory/input name+#?%file-\u00e9.ktr" ),
      ResourceKeyUtils.getContextAsFile( child ) );
    assertEquals( child, loader.deriveKey( parent, "input%20name+%23%3F%25file-%C3%A9.ktr", null ) );
    assertEquals( parent, loader.deriveKey( parent, null, null ) );
    assertEquals( new File( "/tmp/other directory/input.ktr" ),
      ResourceKeyUtils.getContextAsFile( loader.deriveKey( parent, "/tmp/other directory/input.ktr", null ) ) );
    assertEquals( new File( "/tmp/other directory/input.ktr" ),
      ResourceKeyUtils.getContextAsFile( loader.deriveKey( parent, "file:/tmp/other directory/input.ktr", null ) ) );
  }

  @Test
  public void testPreservesRemoteQueryAndFragmentSemantics() throws Exception {
    final URLResourceLoader loader = new URLResourceLoader();
    final ResourceKey parent = loader.createKey( "https://example.com/report directory/report.xml", null );
    final String reference = "../input name.xml?q=one two&literal=one+two&escaped=%2B#part one";
    final ResourceKey child = loader.deriveKey( parent, reference, null );
    assertEquals( "https://example.com/input%20name.xml?q=one%20two&literal=one+two&escaped=%2B#part%20one",
      child.getIdentifier().toString() );
    assertEquals( "https://example.com/a%20b?q=x%20y#z%20w",
      loader.createKey( new URL( "https://example.com/a b?q=x y#z w" ), null ).getIdentifier().toString() );
    assertEquals( "jar:file:/tmp/report%20directory/archive.jar!/input%20name.xml",
      loader.createKey( new URL( "jar:file:/tmp/report directory/archive.jar!/input name.xml" ), null )
        .getIdentifier().toString() );
  }

  @Test
  public void testCreateKeyPassingURLAsVariable() throws ResourceKeyCreationException, MalformedURLException {
    // Test object instance
    URLResourceLoader resourceLoader = new URLResourceLoader();

    //Mock objects
    Map factoryKeys = mock( Map.class );
    URL value = new URL( "http://hitachivantara.com" );

    ResourceKey key = resourceLoader.createKey( value, factoryKeys );
    assertEquals( URLResourceLoader.SCHEMA_NAME, key.getSchema() );
    assertEquals( value, key.getIdentifier() );
  }

  @Test
  public void testCreateKeyPassingNonSupportedObject() throws ResourceKeyCreationException {
    // Test object instance
    URLResourceLoader resourceLoader = new URLResourceLoader();

    //Mock objects
    Map factoryKeys = mock( Map.class );
    Object value = new Object();

    ResourceKey key = resourceLoader.createKey( value, factoryKeys );
    assertEquals( null, key );
  }

  @Test
  public void testCreateKeyPassingStringAsVariable() throws ResourceKeyCreationException {
    // Test object instance
    URLResourceLoader resourceLoader = new URLResourceLoader();

    //Mock objects
    Map factoryKeys = mock( Map.class );
    String value = "http://hitachivantara.com?param=XPTO XPTO";

    ResourceKey key = resourceLoader.createKey( value, factoryKeys );
    assertEquals( URLResourceLoader.SCHEMA_NAME, key.getSchema() );
    assertTrue( key.getIdentifier() instanceof URL );
    assertEquals( "http://hitachivantara.com?param=XPTO%20XPTO", key.getIdentifier().toString() );
  }

  @Test( expected = ResourceKeyCreationException.class )
  public void testCreateKeyPassingInvalidURLStringAsVariable() throws ResourceKeyCreationException {
    // Test object instance
    URLResourceLoader resourceLoader = new URLResourceLoader();

    //Mock objects
    Map factoryKeys = mock( Map.class );
    String value = "invalid://url";

    resourceLoader.createKey( value, factoryKeys );
  }

  @Test
  public void testCreateKeyPassingInvalidString() throws ResourceKeyCreationException {
    // Test object instance
    URLResourceLoader resourceLoader = new URLResourceLoader();

    //Mock objects
    Map factoryKeys = mock( Map.class );
    String value = "";

    ResourceKey key = resourceLoader.createKey( value, factoryKeys );
    assertEquals( null, key );
  }
}
