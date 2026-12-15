/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.reporting.designer.core.settings;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class ProxySettingsTest {
  private Authenticator original;

  @Before
  public void setUp() {
    original = Authenticator.getDefault();
    new ProxySettings() {
      @Override
      public String getProxyUser() {
        return "proxy-user";
      }

      @Override
      public String getProxyPassword() {
        return "test-only";
      }
    }.installAuthenticator();
  }

  @After
  public void tearDown() {
    Authenticator.setDefault( original );
  }

  @Test
  public void expiredCookieOnlySessionIsNotRetriedWithProxyCredentials() throws Exception {
    assertSingleUnauthorizedRequest( null );
  }

  @Test
  public void expiredSessionWithBasicAuthIsNotRetriedWithProxyCredentials() throws Exception {
    assertSingleUnauthorizedRequest( "Basic dXNlcjp0ZXN0" );
  }

  private void assertSingleUnauthorizedRequest( String authorization ) throws Exception {
    AtomicInteger requests = new AtomicInteger();
    HttpServer server = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    server.createContext( "/", exchange -> {
      exchange.getResponseHeaders().add( "WWW-Authenticate", "Basic realm=\"pentaho\"" );
      exchange.sendResponseHeaders( requests.incrementAndGet() == 1 ? 401 : 403, -1 );
      exchange.close();
    } );
    server.start();
    try {
      URI uri = URI.create( "http://127.0.0.1:" + server.getAddress().getPort() );
      HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection( Proxy.NO_PROXY );
      connection.setConnectTimeout( 5000 );
      connection.setReadTimeout( 5000 );
      connection.setRequestProperty( "Cookie", "JSESSIONID=expired" );
      if ( authorization != null ) {
        connection.setRequestProperty( "Authorization", authorization );
      }
      int status = connection.getResponseCode();
      connection.disconnect();
      assertEquals( 1, requests.get() );
      assertEquals( 401, status );
    } finally {
      server.stop( 0 );
    }
  }

  @Test
  public void socks5CredentialsAreLimitedToTheConfiguredProxy() {
    String host = System.getProperty( ProxySettings.SOCKS_PROXY_HOST );
    String port = System.getProperty( ProxySettings.SOCKS_PROXY_PORT );
    try {
      System.clearProperty( ProxySettings.SOCKS_PROXY_HOST );
      System.clearProperty( ProxySettings.SOCKS_PROXY_PORT );
      assertNull( requestSocksCredentials( "proxy.example", 1080 ) );

      System.setProperty( ProxySettings.SOCKS_PROXY_HOST, "proxy.example" );
      assertNotNull( requestSocksCredentials( "proxy.example", 1080 ) );
      for ( String value : new String[] { "0", "invalid" } ) {
        System.setProperty( ProxySettings.SOCKS_PROXY_PORT, value );
        assertNotNull( requestSocksCredentials( "proxy.example", 1080 ) );
        assertNull( requestSocksCredentials( "proxy.example", 1081 ) );
      }
      System.setProperty( ProxySettings.SOCKS_PROXY_PORT, "0x439" );
      assertNotNull( requestSocksCredentials( "proxy.example", 1081 ) );

      System.setProperty( ProxySettings.SOCKS_PROXY_PORT, "1081" );
      assertNull( requestSocksCredentials( "proxy.example", 1080 ) );
      assertNull( requestSocksCredentials( "other.example", 1081 ) );

      PasswordAuthentication credentials = requestSocksCredentials( "proxy.example", 1081 );
      assertNotNull( credentials );
      assertEquals( "proxy-user", credentials.getUserName() );
      assertArrayEquals( "test-only".toCharArray(), credentials.getPassword() );
    } finally {
      restoreProperty( ProxySettings.SOCKS_PROXY_HOST, host );
      restoreProperty( ProxySettings.SOCKS_PROXY_PORT, port );
    }
  }

  private PasswordAuthentication requestSocksCredentials( String host, int port ) {
    return Authenticator.requestPasswordAuthentication( host, null, port, "SOCKS5", "SOCKS authentication", null );
  }

  private void restoreProperty( String key, String value ) {
    if ( value == null ) {
      System.clearProperty( key );
    } else {
      System.setProperty( key, value );
    }
  }

  @Test
  public void proxyChallengeStillReceivesCredentials() {
    assertEquals( "proxy-user", Authenticator.requestPasswordAuthentication(
      "proxy.example", null, 8080, "http", "proxy", "Basic", null, Authenticator.RequestorType.PROXY ).getUserName() );
  }
}
