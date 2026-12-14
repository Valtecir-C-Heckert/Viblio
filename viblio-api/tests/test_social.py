"""Social consent, independent club roles, atomic administration and reading rounds."""
import copy
import time
import concurrent.futures
from datetime import datetime,timezone,timedelta
from test_accounts import api,headers,snapshot,sync,result
from test_friends import setup,accept,data


def call(api,user,path,body=None,method='POST',code=200):
    r=api.request(method,path,headers=headers(user),json=body)
    assert r.status_code==code,r.text
    return r.json()

def get(api,user,path,code=200):return call(api,user,path,method='GET',code=code)
def future(days):return (datetime.now(timezone.utc)+timedelta(days=days)).isoformat()
def club(api,a,name='Clube de leitura'):return call(api,a,'/v1/clubs',{'name':name})['id']
def invite(api,a,b,c):
    call(api,a,f'/v1/clubs/{c}/invite',{'user_id':b['user']['id']})
    call(api,b,f'/v1/clubs/{c}/join')
def role(api,a,b,c,value,code=200):return call(api,a,f"/v1/clubs/{c}/members/{b['user']['id']}",{'role':value},'PATCH',code)

def enabled(api,u):call(api,u,'/v1/me/activity',{'enabled':True},'PATCH')
def session(s,start=0,end=20,identifier='s1'):
    now=int(time.time()*1000)
    s['library']['books'][0].update(currentPage=end,updatedAt=now)
    s['library']['sessions'].append(dict(id=identifier,bookId='book',startPage=start,endPage=end,durationMs=60000,startedAt=now,finishedAt=now+1))
    return s


def test_directory_contains_only_names_and_requires_friend_acceptance(api):
    a,b,c=setup(api)
    # Query keeps this test independent of users created by the rest of the suite.
    query='?q='+b['user']['username']
    listing=get(api,a,'/v1/friends/people'+query)
    assert listing['items']==[dict(id=b['user']['id'],username=b['user']['username'],avatar='',relationship='none')]
    assert 'email' not in str(listing) and 'library' not in str(listing)
    call(api,a,'/v1/friends/requests',{'username':b['user']['username']})
    assert get(api,a,'/v1/friends/people'+query)['items'][0]['relationship']=='outgoing'
    assert get(api,b,'/v1/friends/people?q='+a['user']['username'])['items'][0]['relationship']=='incoming'
    assert get(api,a,'/v1/friends/feed')['items']==[]
    call(api,b,'/v1/friends/'+a['user']['id']+'/accept')
    assert get(api,a,'/v1/friends/people'+query)['items'][0]['relationship']=='accepted'
    get(api,c,'/v1/friends/people?cursor=invalid',422)
    assert api.get('/v1/friends/people').status_code==401


def test_automatic_activity_offline_time_dedup_edits_and_revoke(api):
    a,b,c=setup(api);accept(api,a,b)
    s=data();result(sync(api,b,s))
    assert get(api,b,'/v1/me/activity')=={'enabled':True}
    enabled(api,b)
    # Initial old snapshot is never backfilled.
    assert get(api,a,'/v1/friends/feed')['items']==[]
    session(s,7,25);result(sync(api,b,s,1))
    feed=get(api,a,'/v1/friends/feed');assert len(feed['items'])==1,feed
    event=feed['items'][0]
    assert event['kind']=='read' and event['pages']==18 and event['duration_ms']==60000
    assert event['occurred_at']==s['library']['sessions'][0]['finishedAt']
    assert event['book']['page']==25
    for private in ('NEVER SHARE','notes','appearance','email','coverData','SHELF_READING_GOAL'):
        assert private not in str(feed)
    assert get(api,c,'/v1/friends/feed')['items']==[]
    # Same library/retry does not duplicate; an edited session replaces its event.
    result(sync(api,b,s,2));assert len(get(api,a,'/v1/friends/feed')['items'])==1
    s['library']['sessions'][0]['durationMs']=90000;result(sync(api,b,s,2))
    edited=get(api,a,'/v1/friends/feed')['items'][0]
    assert edited['id']==event['id'] and edited['duration_ms']==90000
    changed=call(api,b,'/v1/me/activity',{'enabled':False},'PATCH')
    assert changed['enabled'] and changed['mode']=='automatic'
    assert len(get(api,a,'/v1/friends/feed')['items'])==1
    enabled(api,b)
    session(s,25,50,'s2');result(sync(api,b,s,3))
    assert len(get(api,a,'/v1/friends/feed')['items'])==2
    call(api,a,'/v1/friends/'+b['user']['id'],method='DELETE')
    assert get(api,a,'/v1/friends/feed')['items']==[]
    get(api,a,'/v1/friends/feed?cursor=invalid',422)


def test_activity_finished_rating_archive_and_deleted_session(api):
    a,b,_=setup(api);accept(api,a,b);s=snapshot();result(sync(api,b,s));enabled(api,b)
    session(s,0,100);s['library']['books'][0]['rating']=4.5;result(sync(api,b,s,1))
    events=get(api,a,'/v1/friends/feed')['items']
    assert {e['kind'] for e in events}=={'started','finished','rated'},events
    done=next(e for e in events if e['kind']=='finished')
    assert done['total_duration_ms']==60000 and done['rating']==4.5
    s['library']['sessions']=[];result(sync(api,b,s,2))
    assert all(e['id']!=done['id'] for e in get(api,a,'/v1/friends/feed')['items'])
    s['library']['books'][0]['archived']=True;result(sync(api,b,s,3))
    assert get(api,a,'/v1/friends/feed')['items']==[]


def test_club_roles_scoped_invitation_and_multiple_admins(api):
    a,b,c=setup(api);one=club(api,a);two=club(api,b,'Outro clube')
    get(api,b,f'/v1/clubs/{one}',404)
    call(api,a,f'/v1/clubs/{one}/invite',{'user_id':b['user']['id']})
    assert next(row for row in get(api,b,'/v1/clubs')['items'] if row['id']==one)['status']=='invited'
    get(api,b,f'/v1/clubs/{one}',404)
    role(api,a,b,one,'admin',404) # cannot grant privileges before consent
    call(api,b,f'/v1/clubs/{one}/join')
    assert get(api,b,f'/v1/clubs/{one}')['role']=='member'
    assert get(api,b,f'/v1/clubs/{two}')['role']=='admin'
    call(api,b,f'/v1/clubs/{one}/invite',{'user_id':c['user']['id']},code=403)
    role(api,a,a,one,'member',409)
    call(api,a,f'/v1/clubs/{one}/leave',code=409)
    role(api,a,b,one,'admin');assert get(api,b,f'/v1/clubs/{one}')['role']=='admin'
    role(api,b,a,one,'member');role(api,a,b,one,'member',403)
    # Transfer demotes the current admin atomically, with no effect on other clubs.
    call(api,b,f'/v1/clubs/{one}/transfer',{'user_id':a['user']['id']})
    assert get(api,b,f'/v1/clubs/{one}')['role']=='member'
    assert get(api,a,f'/v1/clubs/{one}')['role']=='admin'
    assert get(api,b,f'/v1/clubs/{two}')['role']=='admin'
    get(api,c,f'/v1/clubs/{one}',404)
    call(api,b,f'/v1/clubs/{one}',method='DELETE',code=403)
    call(api,a,f'/v1/clubs/{one}',method='DELETE')
    get(api,a,f'/v1/clubs/{one}',404)


def test_concurrent_admin_self_demotion_preserves_one(api):
    a,b,_=setup(api);c=club(api,a);invite(api,a,b,c);role(api,a,b,c,'admin')
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        results=list(pool.map(lambda u:api.patch(f"/v1/clubs/{c}/members/{u['user']['id']}",headers=headers(u),json={'role':'member'}).status_code,(a,b)))
    assert sorted(results)==[200,409]
    members=get(api,a,f'/v1/clubs/{c}')['members']
    assert sum(m['role']=='admin' for m in members)==1


def test_club_voting_progress_stages_discussion_schedule_and_history(api):
    a,b,outsider=setup(api);c=club(api,a);invite(api,a,b,c)
    s=data();result(sync(api,a,s));other=snapshot();other['library']['books'][0]['title']='Other';result(sync(api,b,other))
    proposal=call(api,a,f'/v1/clubs/{c}/proposals',{'book_id':'book'})['id']
    assert call(api,a,f'/v1/clubs/{c}/proposals',{'book_id':'book'})['id']==proposal
    alternative=call(api,b,f'/v1/clubs/{c}/proposals',{'book_id':'book'})['id']
    info=get(api,b,f'/v1/clubs/{c}');cover=next(p for p in info['proposals'] if p['id']==proposal)['cover']
    assert cover and api.get(cover,headers=headers(b)).status_code==200
    assert api.get(cover,headers=headers(outsider)).status_code==404
    assert 'NEVER SHARE' not in str(info) and 'notes' not in str(info)
    call(api,a,f'/v1/clubs/{c}/start',{'proposal_id':proposal,'due_at':future(10)},code=409)
    call(api,a,f'/v1/clubs/{c}/vote',{'proposal_id':proposal})
    call(api,b,f'/v1/clubs/{c}/vote',{'proposal_id':proposal})
    assert get(api,b,f'/v1/clubs/{c}')['proposals'][0]['votes']==2
    call(api,a,f'/v1/clubs/{c}/start',{'proposal_id':alternative,'due_at':future(10)},code=409)
    call(api,b,f'/v1/clubs/{c}/start',{'proposal_id':proposal,'due_at':future(10)},code=403)
    call(api,a,f'/v1/clubs/{c}/start',{'proposal_id':proposal,'due_at':future(10)})
    current=get(api,a,f'/v1/clubs/{c}');round_id=current['round']['id']
    assert next(m for m in current['members'] if m['id']==a['user']['id'])['page']==7
    # Own saved page links to club progress. Manual club page is isolated from own library.
    s['library']['books'][0]['currentPage']=35;result(sync(api,a,s,1))
    assert next(m for m in get(api,b,f'/v1/clubs/{c}')['members'] if m['id']==a['user']['id'])['page']==35
    call(api,b,f'/v1/clubs/{c}/progress',{'page':101},'PATCH',422)
    call(api,b,f'/v1/clubs/{c}/progress',{'page':40},'PATCH')
    assert get(api,b,'/v1/me/library/status')['revision']==1
    call(api,b,f'/v1/clubs/{c}/stages',{'page_limit':50,'discuss_at':future(5)},code=403)
    stage=call(api,a,f'/v1/clubs/{c}/stages',{'page_limit':50,'discuss_at':future(5)})['id']
    path=f'/v1/clubs/{c}/stages/{stage}/messages'
    get(api,b,path,403);call(api,b,path,{'body':'spoiler'},code=403)
    call(api,a,f'/v1/clubs/{c}/schedule',{'due_at':future(3)},'PATCH',422)
    call(api,a,f'/v1/clubs/{c}/schedule',{'due_at':future(3),'shift_stages':True},'PATCH')
    updated=get(api,a,f'/v1/clubs/{c}')['stages'][0]
    assert updated['is_open'] # shifted earlier than now, clamped to now
    call(api,b,path,{'body':'Gostei desta etapa.'})
    messages=get(api,a,path)['items'];assert messages[0]['username']==b['user']['username']
    call(api,a,path+'/'+str(messages[0]['id']),method='DELETE')
    assert get(api,b,path)['items']==[]
    get(api,outsider,path,404)
    call(api,a,f'/v1/clubs/{c}/complete');call(api,a,f'/v1/clubs/{c}/rounds')
    assert get(api,b,f'/v1/clubs/{c}')['round']['state']=='voting'
    assert get(api,b,f'/v1/clubs/{c}?round_id={round_id}')['round']['state']=='completed'
    call(api,b,f'/v1/clubs/{c}/leave');assert api.get(cover,headers=headers(b)).status_code==404


def test_cross_club_resources_inputs_and_private_libraries(api):
    a,b,_=setup(api);one=club(api,a);two=club(api,b)
    s=snapshot();s['library']['collections']=[dict(id='m',title='Archived',kind='manga',archived=True)]
    s['library']['books'][0].update(kind='manga',collectionId='m',sequenceNumber=1)
    result(sync(api,a,s))
    call(api,a,f'/v1/clubs/{one}/proposals',{'book_id':'book'},code=404)
    get(api,a,f'/v1/clubs/{one}?round_id='+get(api,b,f'/v1/clubs/{two}')['round']['id'],404)
    call(api,a,f'/v1/clubs/{one}/transfer',{'user_id':b['user']['id']},code=422)
    call(api,a,'/v1/clubs',{'name':' '},code=422)
    call(api,a,'/v1/clubs',{'name':'x','role':'admin'},code=422)
    assert api.get('/v1/clubs').status_code==401


def test_feed_keyset_pagination_and_moved_session_time(api):
    a,b,_=setup(api);accept(api,a,b);s=snapshot();result(sync(api,b,s));enabled(api,b)
    for n in range(41):session(s,n,n+1,'session-'+str(n))
    result(sync(api,b,s,1));first=get(api,a,'/v1/friends/feed')
    assert len(first['items'])==40 and first['next_cursor']
    second=get(api,a,'/v1/friends/feed?cursor='+first['next_cursor'])
    assert len(second['items'])==2 and not second['next_cursor']
    assert not ({e['id'] for e in first['items']} & {e['id'] for e in second['items']})
    # Moving a session before opt-in removes its prior published activity.
    removed=s['library']['sessions'][0]
    removed['startedAt']=1;removed['finishedAt']=2
    result(sync(api,b,s,2))
    items=get(api,a,'/v1/friends/feed')['items']
    assert len(items)==40 and not get(api,a,'/v1/friends/feed')['next_cursor'] is None
    assert all(e.get('end_page')!=1 for e in items)


def test_edit_and_delete_earlier_session_recalculates_finished_time(api):
    a,b,_=setup(api);accept(api,a,b);s=snapshot();result(sync(api,b,s));enabled(api,b)
    session(s,0,40,'first');result(sync(api,b,s,1))
    session(s,40,100,'last');result(sync(api,b,s,2))
    s['library']['sessions'][0]['durationMs']=120000;result(sync(api,b,s,3))
    finished=next(e for e in get(api,a,'/v1/friends/feed')['items'] if e['kind']=='finished')
    assert finished['duration_ms']==60000 and finished['total_duration_ms']==180000
    s['library']['sessions']=s['library']['sessions'][1:];result(sync(api,b,s,4))
    feed=get(api,a,'/v1/friends/feed')['items']
    finished=next(e for e in feed if e['kind']=='finished')
    assert finished['total_duration_ms']==60000
    assert not any(e['kind']=='read' for e in feed)
    assert finished['book']['page']==100


def test_feed_includes_own_activity_cover_and_respects_friend_sharing(api):
    import uuid, psycopg
    from app.accounts import digest
    from test_api import DSN
    def direct_user():
        identifier=uuid.uuid4();token=uuid.uuid4().hex+uuid.uuid4().hex;name='reader_'+identifier.hex[:12]
        with psycopg.connect(DSN) as db:
            db.execute("INSERT INTO public.viblio_users(id,email,password_hash,is_admin,username) VALUES (%s,%s,'unused-test-hash',false,%s)",(identifier,str(identifier)+'@example.test',name))
            db.execute('INSERT INTO public.viblio_sessions(token_hash,user_id) VALUES (%s,%s)',(digest(token),identifier))
        return {'token':token,'user':{'id':str(identifier),'username':name}}
    a,b,outsider=direct_user(),direct_user(),direct_user();accept(api,a,b)
    sa=data();sb=data()
    result(sync(api,a,sa));result(sync(api,b,sb))
    enabled(api,a);enabled(api,b)
    session(sa,7,20,'a1');result(sync(api,a,sa,1))
    session(sb,7,30,'b1');result(sync(api,b,sb,1))

    feed_a=get(api,a,'/v1/friends/feed')
    assert a['user']['id'] in feed_a['visible_actor_ids']
    assert b['user']['id'] in feed_a['visible_actor_ids']
    actor_ids=[e['actor']['id'] for e in feed_a['items']]
    assert a['user']['id'] in actor_ids and b['user']['id'] in actor_ids
    own=next(e for e in feed_a['items'] if e['actor']['id']==a['user']['id'])
    cover_url=own['book']['cover']
    assert cover_url.startswith('/v1/friends/'+a['user']['id']+'/cover')
    own_cover=api.get(cover_url,headers=headers(a))
    assert own_cover.status_code==200 and own_cover.headers['content-type']=='image/jpeg'
    assert own_cover.headers['cache-control']=='no-store'
    assert api.get(cover_url,headers=headers(outsider)).status_code==404
    assert api.get('/v1/friends/'+a['user']['id']+'/library',headers=headers(a)).status_code==404

    # If a user disables share_activity, they still see their own events, while friends do not.
    with psycopg.connect(DSN) as db:
        db.execute('UPDATE public.viblio_users SET share_activity=false WHERE id=%s',(b['user']['id'],))
    session(sb,30,45,'b2');result(sync(api,b,sb,2))
    feed_b=get(api,b,'/v1/friends/feed')
    b_own_pages=[e.get('end_page') for e in feed_b['items'] if e['actor']['id']==b['user']['id']]
    assert 45 in b_own_pages and 30 in b_own_pages
    feed_a_after=get(api,a,'/v1/friends/feed')
    assert all(e['actor']['id']!=b['user']['id'] for e in feed_a_after['items'])
    assert any(e['actor']['id']==a['user']['id'] for e in feed_a_after['items'])


def _direct_test_user():
    import uuid, psycopg
    from app.accounts import digest
    from test_api import DSN
    identifier=uuid.uuid4();token=uuid.uuid4().hex+uuid.uuid4().hex;name='rx_'+identifier.hex[:12]
    with psycopg.connect(DSN) as db:
        db.execute("INSERT INTO public.viblio_users(id,email,password_hash,is_admin,username) VALUES (%s,%s,'unused-test-hash',false,%s)",(identifier,str(identifier)+'@example.test',name))
        db.execute('INSERT INTO public.viblio_sessions(token_hash,user_id) VALUES (%s,%s)',(digest(token),identifier))
    return {'token':token,'user':{'id':str(identifier),'username':name}}


def test_feed_reactions_authorization_and_aggregation(api):
    a,b,outsider=_direct_test_user(),_direct_test_user(),_direct_test_user()
    accept(api,a,b)
    sb=snapshot();result(sync(api,b,sb));enabled(api,b)
    session(sb,0,50,'rx1');result(sync(api,b,sb,1))
    event_id=next(e['id'] for e in get(api,a,'/v1/friends/feed')['items'] if e['kind']=='read')

    # Outsider cannot react or probe the activity ID.
    assert api.put(f'/v1/friends/feed/{event_id}/reaction',headers=headers(outsider),json={'reaction':'clap'}).status_code==404
    # Invalid reaction rejected.
    assert api.put(f'/v1/friends/feed/{event_id}/reaction',headers=headers(a),json={'reaction':'invalid'}).status_code==422

    # Accepted friend reacts and switches reaction; owner can also react.
    r1=api.put(f'/v1/friends/feed/{event_id}/reaction',headers=headers(a),json={'reaction':'clap'})
    assert r1.status_code==200 and r1.json()['reactions']=={'counts':{'clap':1},'mine':'clap','total':1}
    r2=api.put(f'/v1/friends/feed/{event_id}/reaction',headers=headers(b),json={'reaction':'fire'})
    assert r2.status_code==200 and r2.json()['reactions']=={'counts':{'clap':1,'fire':1},'mine':'fire','total':2}
    r3=api.put(f'/v1/friends/feed/{event_id}/reaction',headers=headers(a),json={'reaction':'fire'})
    assert r3.status_code==200 and r3.json()['reactions']=={'counts':{'fire':2},'mine':'fire','total':2}

    # Feed projection includes aggregated reactions.
    feed_item=next(e for e in get(api,a,'/v1/friends/feed')['items'] if e['id']==event_id)
    assert feed_item['reactions']=={'counts':{'fire':2},'mine':'fire','total':2}

    # Removing reaction updates count and clears mine.
    d1=api.delete(f'/v1/friends/feed/{event_id}/reaction',headers=headers(a))
    assert d1.status_code==200 and d1.json()['reactions']=={'counts':{'fire':1},'mine':None,'total':1}
    assert api.delete(f'/v1/friends/feed/{event_id}/reaction',headers=headers(outsider)).status_code==404


def test_social_summary_counts_invites_votes_and_unread_messages(api):
    a,b,c=_direct_test_user(),_direct_test_user(),_direct_test_user()
    assert get(api,b,'/v1/social/summary')=={'friend_requests':0,'club_invites':0,'open_votes':0,'unread_messages':0,'total':0}

    # Incoming friend request from c -> b
    assert api.post('/v1/friends/requests',headers=headers(c),json={'username':b['user']['username']}).status_code==200
    assert get(api,b,'/v1/social/summary')['friend_requests']==1
    assert get(api,c,'/v1/social/summary')['friend_requests']==0

    # Accept a <-> b, create club with proposal & invite b
    accept(api,a,b)
    sa=snapshot();result(sync(api,a,sa))
    cid=club(api,a,'Clube Resumo')
    call(api,a,f'/v1/clubs/{cid}/invite',{'user_id':b['user']['id']})
    assert get(api,b,'/v1/social/summary')['club_invites']==1

    # B accepts invite; A proposes a book -> open_votes becomes 1 for B until B votes
    call(api,b,f'/v1/clubs/{cid}/join')
    prop=call(api,a,f'/v1/clubs/{cid}/proposals',{'book_id':'book'})['id']
    assert get(api,b,'/v1/social/summary')['open_votes']==1
    call(api,b,f'/v1/clubs/{cid}/vote',{'proposal_id':prop})
    assert get(api,b,'/v1/social/summary')['open_votes']==0

    # Start round, create stage and shift schedule to open it, A posts message -> unread_messages == 1 for B until B reads
    call(api,a,f'/v1/clubs/{cid}/start',{'proposal_id':prop,'due_at':future(10)})
    sid=call(api,a,f'/v1/clubs/{cid}/stages',{'page_limit':50,'discuss_at':future(5)})['id']
    call(api,a,f'/v1/clubs/{cid}/schedule',{'due_at':future(3),'shift_stages':True},'PATCH')
    call(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages',{'body':'Oi grupo'})
    summary_before=get(api,b,'/v1/social/summary')
    assert summary_before['unread_messages']==1 and summary_before['total']==2
    assert get(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages')['items']
    summary_after=get(api,b,'/v1/social/summary')
    assert summary_after['unread_messages']==0 and summary_after['total']==1


def test_admin_stage_lock_early_access_and_clear_messages(api):
    a,b=_direct_test_user(),_direct_test_user()
    accept(api,a,b)
    sa=snapshot();result(sync(api,a,sa))
    cid=club(api,a,'Clube Bloqueio')
    invite(api,a,b,cid)
    prop=call(api,a,f'/v1/clubs/{cid}/proposals',{'book_id':'book'})['id']
    call(api,a,f'/v1/clubs/{cid}/vote',{'proposal_id':prop})
    call(api,a,f'/v1/clubs/{cid}/start',{'proposal_id':prop,'due_at':future(10)})
    sid=call(api,a,f'/v1/clubs/{cid}/stages',{'page_limit':60,'discuss_at':future(5),'is_open':False})['id']

    # Admin can enter and post in a future scheduled (not yet open) chat; normal member cannot see it.
    pre=call(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages',{'body':'Pergunta pronta do admin'})
    admin_msgs=get(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages')
    assert admin_msgs['stage']['is_open'] is False and admin_msgs['stage']['is_locked'] is False
    assert len(admin_msgs['items'])==1 and admin_msgs['items'][0]['id']==pre['id']
    get(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages',code=403)
    call(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages',{'body':'Tentativa'},code=403)
    call(api,b,f"/v1/clubs/{cid}/stages/{sid}/messages/{pre['id']}/reaction",{'reaction':'fire'},'PUT',code=403)
    assert get(api,b,f'/v1/clubs/{cid}/feed')['items'] and all(e['kind']!='comment' for e in get(api,b,f'/v1/clubs/{cid}/feed')['items'])
    assert get(api,b,'/v1/social/summary')['unread_messages']==0
    b_stage=get(api,b,f'/v1/clubs/{cid}')['stages'][0]
    assert b_stage['is_open'] is False and b_stage['comments']==0 and b_stage['unread']==0

    # Non-admin cannot lock/unlock or clear messages.
    call(api,b,f'/v1/clubs/{cid}/stages/{sid}/lock',{'locked':False},'PATCH',code=403)
    call(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages',method='DELETE',code=403)

    # Admin liberates the chat -> member sees prep message, unread count, and can reply.
    unlocked=call(api,a,f'/v1/clubs/{cid}/stages/{sid}/lock',{'locked':False},'PATCH')
    assert unlocked['stage']['is_open'] is True and unlocked['stage']['is_locked'] is False
    assert get(api,b,'/v1/social/summary')['unread_messages']==1
    b_msgs=get(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages')
    assert len(b_msgs['items'])==1 and b_msgs['items'][0]['body']=='Pergunta pronta do admin'
    call(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages',{'body':'Resposta do membro'})

    # Admin locks the already-open chat -> member is immediately blocked (403) and feed hides comments, while admin retains access.
    locked=call(api,a,f'/v1/clubs/{cid}/stages/{sid}/lock',{'locked':True},'PATCH')
    assert locked['stage']['is_open'] is False and locked['stage']['is_locked'] is True
    get(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages',code=403)
    call(api,b,f'/v1/clubs/{cid}/stages/{sid}/messages',{'body':'Bloqueado'},code=403)
    assert all(e['kind']!='comment' for e in get(api,b,f'/v1/clubs/{cid}/feed')['items'])
    call(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages',{'body':'Aviso interno do admin'})
    assert len(get(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages')['items'])==3

    # Admin clears all messages in this stage.
    cleared=call(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages',method='DELETE')
    assert cleared['ok'] is True and cleared['deleted']==3
    assert get(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages')['items']==[]

    # Completed round forbids locking or clearing stage messages.
    call(api,a,f'/v1/clubs/{cid}/complete')
    call(api,a,f'/v1/clubs/{cid}/stages/{sid}/lock',{'locked':False},'PATCH',code=409)
    call(api,a,f'/v1/clubs/{cid}/stages/{sid}/messages',method='DELETE',code=409)




