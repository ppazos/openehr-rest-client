package com.cabolabs.openehr.rest.client

import com.cabolabs.openehr.rest.client.auth.CustomAuth
import com.sun.net.httpserver.HttpServer
import spock.lang.Specification

/**
 * CustomAuth caches the token it got from the login. When the server answers 401 because that token expired, the client
 * has to log in again and repeat the request, only once.
 */
class CustomAuthReloginTest extends Specification {

   HttpServer server
   OpenEhrRestClient client
   int logins
   String validToken
   boolean loginWorks = true
   List requests = []

   def setup()
   {
      server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)

      def reply = { exchange, int status, String json ->
         byte[] bytes = json.getBytes('UTF-8')
         exchange.responseHeaders.add('Content-Type', 'application/json')
         exchange.sendResponseHeaders(status, bytes.length)
         exchange.responseBody.withStream { it.write(bytes) }
      }

      server.createContext('/auth', { exchange ->
         exchange.requestBody.text
         if (!loginWorks) return reply(exchange, 401, '{"message": "auth failed"}')
         validToken = 'token-' + (++logins)
         reply(exchange, 200, '{"token": "' + validToken + '"}')
      })

      server.createContext('/resource', { exchange ->
         requests << [
            method: exchange.requestMethod,
            body:   exchange.requestBody.getText('UTF-8'),
            token:  exchange.requestHeaders.getFirst('Authorization'),
            custom: exchange.requestHeaders.getFirst('openEHR-AUDIT_DETAILS.committer')
         ]
         boolean ok = exchange.requestHeaders.getFirst('Authorization') == 'Bearer ' + validToken
         reply(exchange, ok ? 200 : 401, ok ? '{"result": "ok"}' : '{"message": "Expired token"}')
      })

      server.start()

      def url = "http://127.0.0.1:${server.address.port}"
      client = new OpenEhrRestClient(url, new CustomAuth("$url/auth", 'user@example.com', 'secret'))
   }

   def cleanup()
   {
      server.stop(0)
   }

   private String post(String body)
   {
      def req = client.createConnection('/resource')
      req.setRequestMethod('POST')
      req.setDoOutput(true)
      req.setRequestProperty('openEHR-AUDIT_DETAILS.committer', 'name="John Doe"')
      client.auth.apply(req)
      client.doRequest(req, body)
   }

   def "the token is reused while the server accepts it"()
   {
      when:
      post('{"n": 1}')
      post('{"n": 2}')

      then:
      logins == 1
      requests.size() == 2
   }

   def "an expired token is renewed and the same request is repeated"()
   {
      given:
      post('{"n": 1}')
      validToken = 'something else' // expires the cached token
      requests.clear()

      when:
      def response = post('{"n": 2}')

      then:
      logins == 2
      client.lastResponseCode == 200
      response == '{"result": "ok"}'
      requests*.token == ['Bearer token-1', 'Bearer token-2']
      requests*.method == ['POST', 'POST']
      requests*.body == ['{"n": 2}', '{"n": 2}']
      requests*.custom == ['name="John Doe"', 'name="John Doe"']
   }

   def "the 401 is returned without repeating the request when the new login fails"()
   {
      given:
      post('{"n": 1}')
      validToken = 'something else'
      loginWorks = false
      requests.clear()

      when:
      post('{"n": 2}')

      then:
      client.lastResponseCode == 401
      requests.size() == 1
   }
}
