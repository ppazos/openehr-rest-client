package com.cabolabs.openehr.rest.client.auth

abstract class Authentication {

   abstract def apply(URLConnection request)

   /**
    * Renews the credentials after the server rejected them with a 401.
    * @return true if there are new credentials and the request is worth repeating.
    */
   boolean refresh()
   {
      return false
   }
}