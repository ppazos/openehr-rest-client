package com.cabolabs.openehr.rest.client

import com.cabolabs.openehr.rest.client.auth.NoAuth
import com.sun.net.httpserver.HttpServer
import spock.lang.Specification

/**
 * getTemplates() against a local stub HTTP server (no Atomik needed): each field of an XML template
 * summary is read from the entry with that key.
 */
class OpenEhrRestClientTemplatesTest extends Specification {

   def "template summaries are read from an XML response"()
   {
      given:
      String body = '''<list>
                         <map>
                           <entry key="template_id">vital_signs.v1</entry>
                           <entry key="concept">Vital signs</entry>
                           <entry key="archetype_id">openEHR-EHR-COMPOSITION.encounter.v1</entry>
                           <entry key="created_timestamp">2026-10-06T10:00:00.000Z</entry>
                         </map>
                       </list>'''
      HttpServer server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
      server.createContext('/api/v1/definition/template/adl1.4', { exchange ->
         byte[] bytes = body.getBytes('UTF-8')
         exchange.responseHeaders.add('Content-Type', 'application/xml')
         exchange.sendResponseHeaders(200, bytes.length)
         exchange.responseBody.withStream { it.write(bytes) }
      })
      server.start()
      def client = new OpenEhrRestClient("http://127.0.0.1:${server.address.port}/api/v1", new NoAuth(), ContentTypeEnum.XML)

      when:
      def templates = client.getTemplates()

      then:
      templates.size() == 1
      templates[0].templateId == 'vital_signs.v1'
      templates[0].concept == 'Vital signs'
      templates[0].archetypeId == 'openEHR-EHR-COMPOSITION.encounter.v1'
      templates[0].createdTimestamp == '2026-10-06T10:00:00.000Z'

      cleanup:
      server.stop(0)
   }
}
