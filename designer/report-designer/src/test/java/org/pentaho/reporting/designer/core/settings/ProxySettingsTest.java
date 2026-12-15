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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.Authenticator;
import java.net.PasswordAuthentication;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ProxySettingsTest {
  private static final String PROXY_USER = "proxy-user";
  private static final String PROXY_PASSWORD = "proxy-password";

  private ProxySettings settings;
  private ProxyType originalProxyType;
  private String originalProxyUser;
  private String originalProxyPassword;
  private String originalSocksHost;
  private String originalHttpProxyHost;
  private String originalHttpProxyPort;

  @Before
  public void setUp() {
    settings = new ProxySettings();
    originalProxyType = settings.getProxyType();
    originalProxyUser = settings.getProxyUser();
    originalProxyPassword = settings.getProxyPassword();
    originalSocksHost = System.getProperty( ProxySettings.SOCKS_PROXY_HOST );
    originalHttpProxyHost = System.getProperty( ProxySettings.HTTP_DOT_PROXY_HOST );
    originalHttpProxyPort = System.getProperty( ProxySettings.HTTP_DOT_PROXY_PORT );

    settings.setProxyType( ProxyType.USER_PROXY );
    settings.setProxyUser( PROXY_USER );
    settings.setProxyPassword( PROXY_PASSWORD );
  }

  @After
  public void tearDown() throws Exception {
    restoreSocksHost();
    restoreSystemProperty( ProxySettings.HTTP_DOT_PROXY_HOST, originalHttpProxyHost );
    restoreSystemProperty( ProxySettings.HTTP_DOT_PROXY_PORT, originalHttpProxyPort );
    settings.setProxyType( originalProxyType == null ? ProxyType.AUTO_DETECT_PROXY : originalProxyType );
    settings.setProxyUser( originalProxyUser );
    settings.setProxyPassword( originalProxyPassword );
  }

  @Test
  public void originServerHttpChallengeIsNotAnswered() {
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.SERVER, "http", "repository.example", 8080 ) );
  }

  @Test
  public void originServerHttpsChallengeIsNotAnsweredForAutoDetectProxy() {
    settings.setProxyType( ProxyType.AUTO_DETECT_PROXY );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.SERVER, "https", "repository.example", 8443 ) );
  }

  @Test
  public void noProxyIgnoresPreviouslySavedCredentials() {
    settings.setProxyType( ProxyType.NO_PROXY );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.SERVER, "http", "repository.example", 8080 ) );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.PROXY, "http", "proxy.example", 8080 ) );
  }

  @Test
  public void emptyProxyUserIsNotAnswered() {
    settings.setProxyUser( "" );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.PROXY, "http", "proxy.example", 8080 ) );
  }

  @Test
  public void httpProxyChallengeReceivesCredentials() {
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_HOST, "proxy.example" );
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_PORT, "8080" );
    assertAuthentication(
      settings.getProxyPasswordAuthentication(
        Authenticator.RequestorType.PROXY, "http", "PROXY.EXAMPLE", 8080 ) );
  }

  @Test
  public void originServerIsNotTreatedAsProxyWhenCredentialsProviderProbesProxy() {
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_HOST, "proxy.example" );
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_PORT, "8080" );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.PROXY, "http", "repository.example", 8080 ) );
  }

  @Test
  public void proxyProbeForSameHostButDifferentPortIsNotAnswered() {
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_HOST, "localhost" );
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_PORT, "8080" );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.PROXY, "http", "localhost", 8081 ) );
  }

  @Test
  public void configuredSocksProxyChallengeReceivesCredentials() {
    System.setProperty( ProxySettings.SOCKS_PROXY_HOST, "localhost" );
    assertAuthentication(
      settings.getProxyPasswordAuthentication(
        Authenticator.RequestorType.SERVER, "SOCKS5", "repository.example", 1080 ) );
  }

  @Test
  public void socksChallengeWithoutConfiguredHostIsNotAnswered() {
    System.clearProperty( ProxySettings.SOCKS_PROXY_HOST );
    assertNull( settings.getProxyPasswordAuthentication(
      Authenticator.RequestorType.SERVER, "SOCKS5", "repository.example", 1080 ) );
  }

  private void assertAuthentication( PasswordAuthentication authentication ) {
    assertEquals( PROXY_USER, authentication.getUserName() );
    assertArrayEquals( PROXY_PASSWORD.toCharArray(), authentication.getPassword() );
  }

  private void restoreSocksHost() {
    restoreSystemProperty( ProxySettings.SOCKS_PROXY_HOST, originalSocksHost );
  }

  private void restoreSystemProperty( String key, String value ) {
    if ( value == null ) {
      System.clearProperty( key );
    } else {
      System.setProperty( key, value );
    }
  }
}
