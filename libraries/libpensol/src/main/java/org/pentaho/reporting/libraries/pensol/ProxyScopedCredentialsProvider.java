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

package org.pentaho.reporting.libraries.pensol;

import org.apache.http.auth.AuthScope;
import org.apache.http.auth.Credentials;
import org.apache.http.auth.NTCredentials;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.client.CredentialsProvider;

import java.net.Authenticator;
import java.net.PasswordAuthentication;

final class ProxyScopedCredentialsProvider implements CredentialsProvider {
  @Override
  public void setCredentials( AuthScope authscope, Credentials credentials ) {
    throw new UnsupportedOperationException( "Proxy credentials are read from the PRD proxy configuration" );
  }

  @Override
  public Credentials getCredentials( AuthScope authScope ) {
    if ( authScope == null ) {
      return null;
    }

    String scheme = scheme( authScope );
    if ( !isConfiguredProxy( scheme, authScope.getHost(), authScope.getPort() ) ) {
      return null;
    }

    PasswordAuthentication authentication = Authenticator.requestPasswordAuthentication(
      authScope.getHost(),
      null,
      authScope.getPort(),
      scheme,
      null,
      authScope.getScheme(),
      null,
      Authenticator.RequestorType.PROXY );
    if ( authentication != null ) {
      return credentials( authentication, authScope.getScheme() );
    }

    String user = System.getProperty( scheme + ".proxyUser" ); //NON-NLS
    if ( user == null || user.isEmpty() ) {
      return null;
    }
    String password = System.getProperty( scheme + ".proxyPassword", "" ); //NON-NLS
    return credentials( new PasswordAuthentication( user, password.toCharArray() ), authScope.getScheme() );
  }

  @Override
  public void clear() {
  }

  private boolean isConfiguredProxy( String scheme, String host, int port ) {
    String configuredHost = System.getProperty( scheme + ".proxyHost" ); //NON-NLS
    String configuredPort = System.getProperty( scheme + ".proxyPort" ); //NON-NLS
    if ( configuredHost == null || configuredPort == null ) {
      return false;
    }
    try {
      return configuredHost.equalsIgnoreCase( host ) && Integer.parseInt( configuredPort ) == port;
    } catch ( NumberFormatException e ) {
      return false;
    }
  }

  private Credentials credentials( PasswordAuthentication authentication, String authenticationScheme ) {
    String password = new String( authentication.getPassword() );
    if ( "NTLM".equalsIgnoreCase( authenticationScheme ) ) {
      return new NTCredentials(
        authentication.getUserName(),
        password,
        null,
        System.getProperty( "http.auth.ntlm.domain" ) ); //NON-NLS
    }
    return new UsernamePasswordCredentials( authentication.getUserName(), password );
  }

  private String scheme( AuthScope authScope ) {
    if ( authScope.getOrigin() != null ) {
      return authScope.getOrigin().getSchemeName();
    }
    return authScope.getPort() == 443 ? "https" : "http";
  }
}
