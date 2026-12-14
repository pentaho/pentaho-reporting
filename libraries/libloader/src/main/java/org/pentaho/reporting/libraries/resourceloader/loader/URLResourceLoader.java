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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.libraries.resourceloader.ResourceData;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceKeyCreationException;
import org.pentaho.reporting.libraries.resourceloader.ResourceKeyData;
import org.pentaho.reporting.libraries.resourceloader.ResourceKeyUtils;
import org.pentaho.reporting.libraries.resourceloader.ResourceLoader;
import org.pentaho.reporting.libraries.resourceloader.ResourceLoadingException;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Creation-Date: 05.04.2006, 15:32:36
 *
 * @author Thomas Morgner
 */
public class URLResourceLoader implements ResourceLoader {
  public static final String SCHEMA_NAME = URLResourceLoader.class.getName();
  private static final Log logger = LogFactory.getLog( URLResourceLoader.class );
  private static final Pattern NON_ASCII_PATTERN = Pattern.compile( "[^\\x00-\\x7F]+" );

  public URLResourceLoader() {
  }

  /**
   * Checks, whether this resource loader implementation was responsible for creating this key.
   *
   * @param key
   * @return
   */
  public boolean isSupportedKey( final ResourceKey key ) {
    if ( SCHEMA_NAME.equals( key.getSchema() ) ) {
      return true;
    }
    return false;
  }

  /**
   * Creates a new resource key from the given object and the factory keys.
   *
   * @param value
   * @param factoryKeys
   * @return the created key.
   * @throws org.pentaho.reporting.libraries.resourceloader.ResourceKeyCreationException if creating the key failed.
   */
  public ResourceKey createKey( final Object value, final Map factoryKeys ) throws ResourceKeyCreationException {
    if ( value instanceof URL ) {
      try {
        return new ResourceKey( SCHEMA_NAME, encodeUrl( (URL) value ), factoryKeys );
      } catch ( MalformedURLException | URISyntaxException e ) {
        throw new ResourceKeyCreationException( "Malformed value: " + value, e );
      }
    }
    if ( value instanceof String ) {
      String valueString = (String) value;
      // the 'file' schema is defined to have double-slashes, but the JDK
      // ignores RFC 1738 in that case. So we have to check for these beasts
      // directly ..
      if ( valueString.indexOf( "://" ) >= 0 || valueString.startsWith( "file:/" ) ) {
        try {
          return new ResourceKey( SCHEMA_NAME, encodeUrl( new URL( valueString.replace( " ", "%20" ) ) ),
            factoryKeys );

        } catch ( MalformedURLException | URISyntaxException mfue ) {
          // we dont take this easy!
          throw new ResourceKeyCreationException( "Malformed value: " + value, mfue );
        }
      }
    }

    return null;
  }

  /**
   * Derives a new resource key from the given key. If neither a path nor new factory-keys are given, the parent key is
   * returned.
   * References retain URL query and fragment semantics. Existing percent escapes are preserved.
   * Unicode characters are encoded without normalization to preserve resource identity.
   *
   * @param parent      the parent
   * @param path        the derived path (can be null).
   * @param factoryKeys the optional factory keys (can be null).
   * @return the derived key.
   * @throws org.pentaho.reporting.libraries.resourceloader.ResourceKeyCreationException if the key cannot be derived
   *                                                                                     for any reason.
   */
  public ResourceKey deriveKey( final ResourceKey parent, final String path, final Map factoryKeys )
    throws ResourceKeyCreationException {
    if ( isSupportedKey( parent ) == false ) {
      throw new ResourceKeyCreationException( "Assertation: Unsupported parent key type" );
    }

    try {
      final URL url;
      if ( path != null ) {
        final URL parentUrl = encodeUrl( (URL) parent.getIdentifier() );
        url = encodeUrl( new URL( parentUrl, path.replace( " ", "%20" ) ) );
      } else {
        url = encodeUrl( (URL) parent.getIdentifier() );
      }

      final Map map;
      if ( factoryKeys != null ) {
        map = new HashMap();
        map.putAll( parent.getFactoryParameters() );
        map.putAll( factoryKeys );
      } else {
        map = parent.getFactoryParameters();
      }
      return new ResourceKey( parent.getSchema(), url, map );
    } catch ( MalformedURLException | URISyntaxException e ) {
      throw new ResourceKeyCreationException( "Malformed value: " + path, e );
    }
  }

  private static URL encodeUrl( final URL url ) throws URISyntaxException, MalformedURLException {
    final URI uri;
    if ( url.getAuthority() == null && !url.getPath().startsWith( "/" ) ) {
      uri = new URI( url.getProtocol(), url.getFile(), url.getRef() );
    } else {
      uri = new URI( url.getProtocol(), url.getAuthority(), url.getPath(), url.getQuery(), url.getRef() );
    }
    return new URL( url, encodeUri( uri ) );
  }

  private static String encodeUri( final URI uri ) throws URISyntaxException {
    final String value = uri.toString();
    if ( !StandardCharsets.UTF_8.newEncoder().canEncode( value ) ) {
      throw new URISyntaxException( value, "Invalid Unicode in resource URL" );
    }
    // URI.toASCIIString() normalizes Unicode to NFC, which can change filenames.
    final String encoded = NON_ASCII_PATTERN.matcher( value )
      .replaceAll( match -> URLEncoder.encode( match.group(), StandardCharsets.UTF_8 ) );
    if ( uri.getRawAuthority() == null ) {
      return preserveEscapes( encoded );
    }

    final int authorityStart = encoded.indexOf( "//" ) + 2;
    if ( authorityStart < 2 ) {
      throw new URISyntaxException( value, "Invalid URL authority" );
    }
    int authorityEnd = encoded.length();
    for ( char separator : new char[] { '/', '?', '#' } ) {
      final int separatorIndex = encoded.indexOf( separator, authorityStart );
      if ( separatorIndex >= 0 ) {
        authorityEnd = Math.min( authorityEnd, separatorIndex );
      }
    }
    final String authority = encoded.substring( authorityStart, authorityEnd );
    // URI leaves IPv6 scope escapes unchanged only when the authority starts with the IPv6 literal.
    return preserveEscapes( encoded.substring( 0, authorityStart ) )
      + ( authority.startsWith( "[" ) ? authority : preserveEscapes( authority ) )
      + preserveEscapes( encoded.substring( authorityEnd ) );
  }

  private static String preserveEscapes( final String encoded ) {
    return encoded.replaceAll( "%25([0-9a-fA-F]{2})", "%$1" );
  }

  public URL toURL( final ResourceKey key ) {
    return (URL) key.getIdentifier();
  }

  public ResourceData load( final ResourceKey key ) throws ResourceLoadingException {
    if ( isSupportedKey( key ) == false ) {
      throw new ResourceLoadingException( "Key format is not recognized." );
    }
    return new URLResourceData( key );
  }

  /**
   * Creates a String version of the resource key that can be used to generate a new ResourceKey object via
   * deserialization
   *
   * @param bundleKey
   * @param key
   */
  public String serialize( ResourceKey bundleKey, final ResourceKey key ) {
    // Validate the parameter
    if ( key == null ) {
      throw new NullPointerException( "The ResourceKey can not be null" );
    }
    if ( isSupportedKey( key ) == false ) {
      throw new IllegalArgumentException( "Key format is not recognized." );
    }
    if ( !( key.getIdentifier() instanceof URL ) ) {
      throw new IllegalArgumentException( "ResourceKey is invalid - identifier is not a URL object" );
    }

    // Log information
    logger.debug( "Serializing a Classloader Resource Key..." );
    if ( key.getParent() != null ) {
      logger.warn( "Serializing a Classloader Resource Key which contains a parent: key=[" + bundleKey + "] parent=["
        + key.getParent() + "]" );
    }

    // Serialize the key
    final URL url = (URL) key.getIdentifier();
    final String result = ResourceKeyUtils.createStringResourceKey
      ( key.getSchema().toString(), url.toExternalForm(), key.getFactoryParameters() );
    logger.debug( "Serialized Classloader Resource Key: [" + result + "]" );
    return result;
  }

  /**
   * Parses the input string and returns a newly created ResourceKey based on the string data
   */
  public ResourceKey deserialize( final ResourceKey bundleKey, String stringKey ) throws ResourceKeyCreationException {
    // Parse the data
    ResourceKeyData keyData = ResourceKeyUtils.parse( stringKey );

    // Validate the data
    if ( SCHEMA_NAME.equals( keyData.getSchema() ) == false ) {
      throw new ResourceKeyCreationException( "Serialized version of key does not contain correct schema" );
    }

    // Create and return a new key
    try {
      return createKey( new URL( keyData.getIdentifier() ), keyData.getFactoryParameters() );
    } catch ( MalformedURLException mfue ) {
      throw new ResourceKeyCreationException( "Malformed value: " + keyData.getIdentifier() );
    }
  }

  public boolean isSupportedDeserializer( String data ) {
    return SCHEMA_NAME.equals( ResourceKeyUtils.readSchemaFromString( data ) );
  }
}
